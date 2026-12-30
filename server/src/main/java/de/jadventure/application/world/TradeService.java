package de.jadventure.application.world;

import de.jadventure.application.world.Persistence.TradePlayer;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import de.jadventure.business.world.trade.Market;
import de.jadventure.business.world.trade.Market.Buyback;
import de.jadventure.business.world.trade.TradeCommit;
import de.jadventure.business.world.trade.TradeReceipt;
import de.jadventure.business.world.trade.TradeReceipt.Direction;
import de.jadventure.business.world.trade.TradeReceipt.Line;
import de.jadventure.business.world.trade.TradeReceipt.Statement;
import de.jadventure.business.world.trade.Wallet;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.NoSuchFileException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Confirm cart trades with merchants and direct swaps between two authorized characters.
 *
 * <p>Browse the merchant from its current area and prepare a preview over the exact selected pieces. Confirmation
 * checks the original quote or swap, current access and changed inventory before booking. If the purchase or sale has
 * already committed, the original receipt is the authority for replay.</p>
 *
 * <p>The confirmed batch coordinates item ownership, stock and money. The caller is responsible for translating an
 * observer's visible merchant reference before entering this service.</p>
 */
@Singleton
public final class TradeService {
    /** One confirmed cart or side has at most this many whole pieces. */
    private static final int LINE_LIMIT = 16;
    /** Maximum simultaneous unexpired private grants per seller at one merchant. */
    private static final int BUYBACK_LIMIT = 50;
    /** Short validity period for an issued market quote. */
    private static final Duration QUOTE_LIFE = Duration.ofSeconds(30);
    /** Maximum lifetime of an unfinished direct swap. */
    private static final Duration SWAP_LIFE = Duration.ofMinutes(2);
    /** Fixed real-time buyback rights. */
    private static final Duration BUYBACK_LIFE = Duration.ofHours(1);
    /** Active character and shared area authority. */
    private final PlayerVisits visits;
    /** Uses the same combat tail as the rest of the world. */
    private final CombatService combat;
    /** Regular server snapshot adapter. */
    private final Persistence persistence;
    /** One current market quote per canonical character. */
    private final Map<String, Issued> quotes = new HashMap<>();
    /** Active negotiation state, keyed by proposal ID. */
    private final Map<UUID, Swap> swaps = new LinkedHashMap<>();

    /**
     * Use real world visits, combat authority and the same atomic store as possessions.
     * @param visits active visit directory
     * @param combat server combat service
     * @param persistence local snapshot adapter
     */
    public TradeService(PlayerVisits visits, CombatService combat, Persistence persistence) {
        this.visits = visits;
        this.combat = combat;
        this.persistence = persistence;
    }

    /**
     * Read the merchant's exact current public pieces and the caller's own buyback rights.
     * @param visit active caller
     * @param marketId registered market address
     * @param merchant exact living contact
     * @param now authoritative wall clock
     * @return personal priced stock and holdings
     * @throws IOException if the catalog or wallet cannot be restored
     * @throws IllegalStateException if the visit is no longer active
     * @throws IllegalArgumentException if the market or merchant is unavailable to this character
     * @throws ArithmeticException if a displayed price overflows
     */
    public synchronized Catalog browse(Visit visit, String marketId, UUID merchant, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            Market market = market(marketId);
            requireMerchant(visit, player, area, market, merchant);
            var rights = market.buybacks().stream().filter(row -> row.owner().equals(visit.playerId())
                    && now.isBefore(row.until())).map(row -> new BuybackOffer(line(row.piece(), Direction.BUYBACK, row.price()),
                    row.until())).toList();
            return new Catalog(market.version(), wallet(owner(visit)).balance(),
                    market.stock().stream().map(piece -> line(piece, Direction.BUY, price(piece, rate(market, piece).buying()))).toList(),
                    rights);
        });
    }

    /**
     * Replace the caller's prior quote with a checked read-only cart preview.
     * @param visit active caller
     * @param marketId registered market address
     * @param merchant exact living contact
     * @param lines individual requested pieces and directions
     * @param now authoritative wall clock
     * @return immutable quote for explicit confirmation
     * @throws IOException if required saved state cannot be restored
     * @throws IllegalStateException if the visit is no longer active
     * @throws IllegalArgumentException if the merchant, cart or funds are invalid
     * @throws ArithmeticException if a price or balance overflows
     * @throws DateTimeException if the quote deadline cannot be represented
     */
    public synchronized Quote preview(Visit visit, String marketId, UUID merchant, List<Selection> lines, Instant now)
            throws IOException {
        List<Selection> requested = List.copyOf(lines);
        if (requested.isEmpty() || requested.size() > LINE_LIMIT
                || requested.stream().map(Selection::piece).distinct().count() != requested.size()) {
            throw new IllegalArgumentException("Invalid cart size or duplicate piece");
        }
        return visits.duringVisit(visit, (player, area, location) -> {
            Market market = market(marketId);
            requireMerchant(visit, player, area, market, merchant);
            Player saved = committed(player, visit);
            Wallet wallet = wallet(owner(visit));
            Cart cart = plan(visit, saved, wallet, market, requested, now);
            Map<UUID, Instant> deadlines = new LinkedHashMap<>();
            for (Line entry : cart.statement().pieces()) {
                if (entry.direction() == Direction.BUYBACK) {
                    market.buybacks().stream().filter(row -> row.piece().pieceId().equals(entry.item())).findFirst()
                            .ifPresent(row -> deadlines.put(entry.item(), row.until()));
                }
            }
            Quote quote = new Quote(UUID.randomUUID(), market.id(), merchant, market.version(), now.plus(QUOTE_LIFE),
                    cart.statement().pieces(), deadlines, cart.statement().balance(), cart.statement().paid(), cart.statement().received());
            quotes.values().removeIf(issued -> !now.isBefore(issued.quote().until()));
            quotes.put(visit.playerId(), new Issued(visit, quote, requested, saved.ownership().snapshotVersion(), wallet.version()));
            return quote;
        });
    }

    /**
     * Confirm the exact original quote or recover the caller’s original receipt.
     * @param visit current authorized character
     * @param quoteId exact previously issued quote
     * @param order submitted order identity, possibly a fresh retry
     * @param now authoritative wall clock
     * @return private confirmed receipt
     * @throws IOException if the atomic booking or outcome recovery fails
     * @throws IllegalStateException if the visit is no longer active
     * @throws IllegalArgumentException if the order or quote is invalid or its prerequisites changed
     * @throws ArithmeticException if a price, balance or version overflows
     * @throws DateTimeException if a buyback deadline cannot be represented
     */
    public synchronized Result confirm(Visit visit, UUID quoteId, UUID order, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            Optional<Result> accepted = replay(visit, quoteId, 0, order);
            if (accepted.isPresent()) {
                player.publishOwnership(committed(player, visit).ownership());
                quotes.computeIfPresent(visit.playerId(), (owner, quote) -> quote.quote().id().equals(quoteId) ? null : quote);
                return accepted.orElseThrow();
            }
            Issued issued = quotes.get(visit.playerId());
            if (issued == null || issued.visit() != visit || !issued.quote().id().equals(quoteId)
                    || !now.isBefore(issued.quote().until())) {
                throw new IllegalArgumentException("Cart preview unavailable");
            }
            Quote quote = issued.quote();
            Market market = market(quote.market());
            requireMerchant(visit, player, area, market, quote.merchant());
            Player saved = committed(player, visit);
            Wallet wallet = wallet(owner(visit));
            if (market.version() != quote.version() || saved.ownership().snapshotVersion() != issued.playerVersion()
                    || wallet.version() != issued.walletVersion()) {
                throw new IllegalArgumentException("Cart changed; request another preview");
            }
            Cart cart = plan(visit, saved, wallet, market, issued.selection(), now);
            if (!cart.statement().pieces().equals(quote.lines()) || cart.statement().balance() != quote.balance()) {
                throw new IllegalArgumentException("Cart changed; request another preview");
            }
            var receipt = new TradeReceipt(order, quoteId, 0, visit.playerId(), now, cart.statement(), Optional.empty());
            var staged = ownership(saved, cart.possessions());
            persistence.commitTrade(List.of(new TradePlayer(player, staged, saved.name())),
                    List.of(cart.market(), cart.wallet(), receipt, new TradeCommit(quoteId, order)));
            player.publishOwnership(staged);
            quotes.remove(visit.playerId());
            return result(receipt, visit);
        });
    }

    /**
     * Read the original outcome for only the admitting participant.
     * @param visit currently authorized character
     * @param order original order identity, possibly from before a restart
     * @return private receipt if the character took part
     * @throws IOException if existing receipt data cannot be read
     * @throws IllegalStateException if the visit is no longer active
     */
    public synchronized Optional<Result> receipt(Visit visit, UUID order) throws IOException {
        var recorded = visits.duringVisit(visit, (player, area, location) -> loadReceipt(order)
                .filter(outcome -> outcome.forOwner(visit.playerId()).isPresent()));
        if (recorded.isEmpty()) {
            return Optional.empty();
        }
        TradeReceipt outcome = recorded.orElseThrow();
        reconcile(outcome.proposal(), visit);
        return Optional.of(result(outcome, visit));
    }


    /**
     * Discard only the unconfirmed cart attached to one exact outgoing visit.
     * @param visit exact previous authorization
     */
    public synchronized void withdrawCart(Visit visit) {
        quotes.computeIfPresent(visit.playerId(), (owner, quote) -> quote.visit() == visit ? null : quote);
    }

    /**
     * Read the character's current confirmed currency.
     * @param visit active account character
     * @return amount in smallest units
     * @throws IOException if a saved wallet cannot be read
     * @throws IllegalStateException if the visit is no longer active
     */
    public long balance(Visit visit) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> wallet(owner(visit)).balance());
    }

    /**
     * Open a private negotiation between two nearby living, available characters.
     * @param first proposer
     * @param second invited character
     * @param now authoritative wall clock
     * @return bound initial proposal
     * @throws IOException if a prior attempted booking cannot be resolved
     * @throws IllegalStateException if either visit is no longer active
     * @throws IllegalArgumentException if the visits cannot trade or already have a swap
     * @throws DateTimeException if the proposal deadline cannot be represented
     */
    public synchronized Proposal openSwap(Visit first, Visit second, Instant now) throws IOException {
        visits.requireCurrent(first);
        visits.requireCurrent(second);
        for (Swap pending : List.copyOf(swaps.values())) {
            boolean stale = !now.isBefore(pending.until) || !current(pending.first) || !current(pending.second);
            if (stale || pending.contains(first) || pending.contains(second)) {
                if (!settled(pending) && stale) {
                    release(pending);
                }
            }
        }
        return visits.duringPair(first, second, (a, b, area) -> {
            requirePair(first, second, a, b, area);
            if (swaps.values().stream().anyMatch(swap -> swap.contains(first) || swap.contains(second))) {
                throw new IllegalArgumentException("A character already has a swap");
            }
            var swap = new Swap(UUID.randomUUID(), first, second, now.plus(SWAP_LIFE));
            swaps.put(swap.id, swap);
            return swap.proposal();
        });
    }

    /**
     * Read a pending invitation or the exact terms available to the participant.
     * @param visit participant's current token
     * @param now authoritative clock
     * @return the participant's proposed swap, if active
     * @throws IOException if a prior attempted booking cannot be reconciled
     * @throws IllegalStateException if the visit is no longer active
     */
    public synchronized Optional<Proposal> pendingSwap(Visit visit, Instant now) throws IOException {
        visits.requireCurrent(visit);
        var pending = swaps.values().stream().filter(swap -> swap.contains(visit)).findFirst();
        if (pending.isEmpty()) {
            return Optional.empty();
        }
        Swap swap = pending.orElseThrow();
        if (settled(swap) || !now.isBefore(swap.until) || !current(swap.other(visit))) {
            return Optional.empty();
        }
        return Optional.of(swap.proposal());
    }

    /**
     * Replace the caller's side of the swap and revoke both earlier consents.
     * @param visit proposing participant
     * @param id swap identity
     * @param terms exact carry items and currency to give
     * @param now authoritative wall clock
     * @return same proposal with a new revision
     * @throws IOException if the inventory or wallet cannot be checked
     * @throws IllegalStateException if either visit is no longer active
     * @throws IllegalArgumentException if the swap, offered pieces or funds are unavailable
     * @throws ArithmeticException if the offer revision overflows
     */
    public synchronized Proposal offer(Visit visit, UUID id, Terms terms, Instant now) throws IOException {
        Swap swap = activeSwap(visit, id, now);
        return visits.duringPair(swap.first, swap.second, (first, second, area) -> {
            requirePair(swap.first, swap.second, first, second, area);
            Player player = visit == swap.first ? first : second;
            Player saved = committed(player, visit);
            Wallet wallet = wallet(owner(visit));
            checkOffer(terms, saved, wallet);
            var offered = pieces(saved, terms).stream().map(piece -> line(piece, Direction.GIVE, 0)).toList();
            if (visit == swap.first) {
                swap.left = terms;
                swap.leftLines = offered;
            } else {
                swap.right = terms;
                swap.rightLines = offered;
            }
            swap.update();
            visits.setTradeHold(visit, new PlayerVisits.TradeHold(swap.id, swap.other(visit),
                    Set.copyOf(terms.pieces()), terms.money(), swap.until));
            return swap.proposal();
        });
    }

    /**
     * Accept only the exact current revision. Acceptance never books balances or pieces.
     * @param visit consenting participant
     * @param id swap identity
     * @param revision exact displayed proposal revision
     * @param now authoritative wall clock
     * @return current stage with both consent flags
     * @throws IOException if a prior attempted booking cannot be reconciled
     * @throws IllegalStateException if either visit is no longer active
     * @throws IllegalArgumentException if the proposal, revision or reservations are invalid
     */
    public synchronized Proposal consent(Visit visit, UUID id, long revision, Instant now) throws IOException {
        Swap swap = activeSwap(visit, id, now);
        return visits.duringPair(swap.first, swap.second, (first, second, area) -> {
            requirePair(swap.first, swap.second, first, second, area);
            swap.requireVersion(revision);
            if (swap.left == null || swap.right == null || swap.left.empty() && swap.right.empty()) {
                throw new IllegalArgumentException("Swap needs both terms and a transfer");
            }
            checkReservations(swap, now);
            if (visit == swap.first) {
                swap.leftAccepted = true;
            } else {
                swap.rightAccepted = true;
            }
            return swap.proposal();
        });
    }

    /**
     * Explicitly release both reservations without booking a transfer.
     * @param visit cancelling authorized participant
     * @param id swap identity
     * @throws IOException if a prior attempted booking cannot be reconciled
     * @throws IllegalStateException if the visit is no longer active
     */
    public synchronized void cancel(Visit visit, UUID id) throws IOException {
        visits.requireCurrent(visit);
        Swap swap = swaps.get(id);
        if (swap != null && swap.contains(visit) && !settled(swap)) {
            release(swap);
        }
    }

    /**
     * Atomically commit both character and wallet snapshots, the shared receipt and its proposal binding.
     * @param visit confirming participant
     * @param id exact swap identity
     * @param revision both participants' consented revision
     * @param order submitted order identity, possibly a fresh retry
     * @param now authoritative wall clock
     * @return original or newly confirmed private result
     * @throws IOException if the atomic booking or outcome recovery fails
     * @throws IllegalStateException if a required visit is no longer active
     * @throws IllegalArgumentException if the order, terms or proposal revision cannot be confirmed
     * @throws ArithmeticException if a balance or snapshot version overflows
     */
    public synchronized Result confirmSwap(Visit visit, UUID id, long revision, UUID order, Instant now) throws IOException {
        if (revision <= 0) {
            throw new IllegalArgumentException("Invalid direct swap revision");
        }
        Optional<Result> prior = visits.duringVisit(visit, (player, area, location) -> replay(visit, id, revision, order));
        if (prior.isPresent()) {
            reconcile(id, visit);
            return prior.orElseThrow();
        }
        Swap swap = activeSwap(visit, id, now);
        return visits.duringPair(swap.first, swap.second, (first, second, area) -> {
            requirePair(swap.first, swap.second, first, second, area);
            swap.requireVersion(revision);
            if (!swap.leftAccepted || !swap.rightAccepted) {
                throw new IllegalArgumentException("Swap requires both consents");
            }
            checkReservations(swap, now);
            Player savedFirst = committed(first, swap.first);
            Player savedSecond = committed(second, swap.second);
            Wallet firstWallet = wallet(owner(swap.first));
            Wallet secondWallet = wallet(owner(swap.second));
            checkOffer(swap.left, savedFirst, firstWallet);
            checkOffer(swap.right, savedSecond, secondWallet);
            var fromFirst = pieces(savedFirst, swap.left);
            var fromSecond = pieces(savedSecond, swap.right);
            if (!swap.leftLines.equals(fromFirst.stream().map(piece -> line(piece, Direction.GIVE, 0)).toList())
                    || !swap.rightLines.equals(fromSecond.stream().map(piece -> line(piece, Direction.GIVE, 0)).toList())) {
                throw new IllegalArgumentException("Reserved piece changed; renew the swap terms");
            }
            var left = exchange(swap.first, savedFirst, firstWallet, swap.left, swap.right, fromFirst, fromSecond);
            var right = exchange(swap.second, savedSecond, secondWallet, swap.right, swap.left, fromSecond, fromFirst);
            var firstStage = ownership(savedFirst, left.possessions());
            var secondStage = ownership(savedSecond, right.possessions());
            var receipt = new TradeReceipt(order, id, revision, visit.playerId(), now, left.statement(),
                    Optional.of(right.statement()));
            swap.bookingUncertain = true;
            persistence.commitTrade(List.of(new TradePlayer(first, firstStage, savedFirst.name()),
                    new TradePlayer(second, secondStage, savedSecond.name())),
                    List.of(left.wallet(), right.wallet(), receipt, new TradeCommit(id, order)));
            first.publishOwnership(firstStage);
            second.publishOwnership(secondStage);
            release(swap);
            return result(receipt, visit);
        });
    }

    /**
     * Refresh each current admission independently after recovering a committed outcome.
     * @param proposal identity already confirmed by a persisted receipt
     * @param requester authorized admission or null during background cleanup
     * @throws IOException if a current participant’s committed snapshot cannot be read
     */
    private void reconcile(UUID proposal, Visit requester) throws IOException {
        Swap pending = swaps.get(proposal);
        List<Visit> participants = new ArrayList<>();
        if (pending != null) {
            participants.add(pending.first);
            participants.add(pending.second);
        }
        if (requester != null && !participants.contains(requester)) {
            participants.add(requester);
        }
        IOException failure = null;
        for (Visit participant : participants) {
            try {
                refreshOwnership(participant);
            } catch (IOException unreadable) {
                if (failure == null) {
                    failure = unreadable;
                } else if (failure != unreadable) {
                    failure.addSuppressed(unreadable);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
        if (pending != null) {
            release(pending);
        }
    }

    /**
     * Publish the newest durable state only on the exact admission if it is still active.
     * @param visit originally participating or currently requesting admission
     * @throws IOException if the current participant’s ownership cannot be read
     */
    private void refreshOwnership(Visit visit) throws IOException {
        if (!current(visit)) {
            return;
        }
        try {
            visits.duringVisit(visit, (player, area, location) -> {
                player.publishOwnership(committed(player, visit).ownership());
                return null;
            });
        } catch (IllegalStateException unavailable) {
            if (current(visit)) {
                throw unavailable;
            }
        }
    }

    /**
     * Stage a complete market change after checking current ownership, availability, pricing and capacity.
     * @param visit exact authorized buyer or seller
     * @param player current durable player
     * @param wallet current durable wallet
     * @param market current market
     * @param requests exact selected items
     * @param now authoritative time
     * @return complete detached cart
     */
    private Cart plan(Visit visit, Player player, Wallet wallet, Market market, List<Selection> requests, Instant now) {
        var stock = new ArrayList<>(market.stock());
        var buybacks = new ArrayList<>(market.buybacks().stream().filter(row -> now.isBefore(row.until())).toList());
        var owned = player.ownership().possessions();
        var carried = new ArrayList<>(owned.carried());
        var lines = new ArrayList<Line>();
        var reservation = visits.tradeHold(visit, now);
        long paid = 0;
        long received = 0;
        for (Selection request : requests) {
            switch (request.direction()) {
                case BUY -> {
                    ItemPiece piece = stock.stream().filter(item -> item.pieceId().equals(request.piece()))
                            .findFirst().orElseThrow(() -> new IllegalArgumentException("Stock unavailable"));
                    long price = price(piece, rate(market, piece).buying());
                    paid = Math.addExact(paid, price);
                    stock.remove(piece);
                    carried.add(piece);
                    lines.add(line(piece, Direction.BUY, price));
                }
                case SELL -> {
                    if (reservation != null && reservation.items().contains(request.piece())) {
                        throw new IllegalArgumentException("Piece reserved for barter");
                    }
                    ItemPiece piece = transferable(owned.carriedPiece(request.piece()));
                    long tariff = rate(market, piece).selling();
                    if (tariff < 0 || buybacks.stream().filter(row -> row.owner().equals(visit.playerId())).count() >= BUYBACK_LIMIT) {
                        throw new IllegalArgumentException("Sale unavailable");
                    }
                    long price = price(piece, tariff);
                    received = Math.addExact(received, price);
                    carried.remove(piece);
                    buybacks.add(new Buyback(visit.playerId(), piece, price, now.plus(BUYBACK_LIFE)));
                    lines.add(line(piece, Direction.SELL, price));
                }
                case BUYBACK -> {
                    Buyback row = buybacks.stream().filter(hold -> hold.owner().equals(visit.playerId())
                            && hold.piece().pieceId().equals(request.piece())).findFirst()
                            .orElseThrow(() -> new IllegalArgumentException("Private buyback unavailable"));
                    paid = Math.addExact(paid, row.price());
                    buybacks.remove(row);
                    carried.add(row.piece());
                    lines.add(line(row.piece(), Direction.BUYBACK, row.price()));
                }
                default -> throw new IllegalArgumentException("Unsupported cart action");
            }
        }
        long balance = checkedBalance(wallet.balance(), paid, received);
        if (reservation != null && balance < reservation.money()) {
            throw new IllegalArgumentException("Currency reserved for barter");
        }
        return new Cart(transferred(player, carried), wallet.withBalance(balance), market.next(stock, buybacks),
                new Statement(visit.playerId(), lines, balance, paid, received));
    }

    /**
     * Check both participants' still-live holds before consenting or committing.
     * @param swap current exchange
     * @param now authoritative time
     */
    private void checkReservations(Swap swap, Instant now) {
        for (Visit participant : List.of(swap.first, swap.second)) {
            var hold = visits.tradeHold(participant, now);
            if (hold == null || !hold.swap().equals(swap.id)) {
                throw new IllegalArgumentException("Trade reservation expired or revoked");
            }
        }
    }

    /**
     * Look up a registered market, never accepting arbitrary stock supplied by a caller.
     * @param id canonical market address
     * @return current stored stock and rules
     * @throws IOException if the market is not readable
     */
    private Market market(String id) throws IOException {
        String canonical = Id.normalize(id);
        if (!canonical.startsWith("market:")) {
            throw new IllegalArgumentException("Invalid market address");
        }
        return persistence.load(canonical.replace(':', '/'));
    }

    /**
     * Require the exact authorized contact and a clear nearby ray.
     * @param visit calling visit
     * @param player admitted character
     * @param area active area
     * @param market registered merchant stock
     * @param merchant exact NPC identity
     */
    private void requireMerchant(Visit visit, Player player, Area area, Market market, UUID merchant) {
        requireAvailable(visit, player);
        if (!market.area().equals(visit.location().areaId())
                || area.npcs().stream().filter(npc -> npc.npcId().equals(merchant) && npc.vulnerable())
                .flatMap(npc -> npc.placement().stream())
                .noneMatch(placed -> placed.id().equals(market.placement())
                        && new TerrainSight(area, visit.location().cell()).sees(placed.position(), 2))) {
            throw new IllegalArgumentException("Merchant out of reach");
        }
    }

    /**
     * Check both characters' current location, route of sight and combat status.
     * @param first exact first visit
     * @param second exact second visit
     * @param a first character
     * @param b second character
     * @param area shared live area
     */
    private void requirePair(Visit first, Visit second, Player a, Player b, Area area) {
        requireAvailable(first, a);
        requireAvailable(second, b);
        if (!new TerrainSight(area, first.location().cell()).sees(second.location().cell(), 1)
                || !new TerrainSight(area, second.location().cell()).sees(first.location().cell(), 1)) {
            throw new IllegalArgumentException("Trade participants are not in reach");
        }
    }

    /**
     * Use the shared combat rule for trade availability.
     * @param visit exact actor visit
     * @param player active character
     */
    private void requireAvailable(Visit visit, Player player) {
        if (!player.combatVitals().alive() || combat.inCombat(visit)) {
            throw new IllegalArgumentException("Character cannot trade during combat or defeat");
        }
    }

    /**
     * Restore the newest durable player state without bypassing admission identity.
     * @param player active character
     * @param visit exact visit token
     * @return current durable state or the unsaved initial player
     * @throws IOException if the saved state is unreadable or has another character basis
     */
    private Player committed(Player player, Visit visit) throws IOException {
        try {
            Player saved = persistence.load("player/" + owner(visit));
            if (!saved.sameOwnershipBasis(player)) {
                throw new IOException("Trade player snapshot mismatch");
            }
            return saved;
        } catch (NoSuchFileException missing) {
            return player;
        }
    }

    /**
     * Load the current private balance. Newly created characters start with zero.
     * @param owner player snapshot key without prefix
     * @return current wallet or its unpersisted starting state
     * @throws IOException if a saved wallet is invalid
     */
    private Wallet wallet(String owner) throws IOException {
        try {
            return persistence.load("wallet/" + owner);
        } catch (NoSuchFileException missing) {
            return new Wallet(owner, 0);
        }
    }

    /**
     * Recover the original receipt by exact order or proposal after checking the calling participant.
     * @param visit authorized character
     * @param proposal originally issued quote or swap identity
     * @param revision exact accepted revision
     * @param order submitted order identity, possibly a fresh retry
     * @return the original result, with the original order, if the proposal is committed
     * @throws IOException if a binding or receipt cannot be restored
     * @throws IllegalArgumentException if the order, participant or proposal revision does not match
     */
    private Optional<Result> replay(Visit visit, UUID proposal, long revision, UUID order) throws IOException {
        var receipt = loadReceipt(order);
        if (receipt.isEmpty()) {
            receipt = committedTrade(proposal);
        }
        return receipt.map(outcome -> {
            if (!outcome.proposal().equals(proposal) || outcome.revision() != revision
                    || outcome.forOwner(visit.playerId()).isEmpty()) {
                throw new IllegalArgumentException("Trade order unavailable or parameters differ");
            }
            return result(outcome, visit);
        });
    }

    /**
     * Resolve the write-once proposal binding and verify the referenced receipt.
     * @param proposal issued quote or swap identity
     * @return original receipt if an atomic proposal binding exists
     * @throws IOException if the binding or its original receipt is unreadable or inconsistent
     */
    private Optional<TradeReceipt> committedTrade(UUID proposal) throws IOException {
        TradeCommit commit;
        try {
            commit = persistence.load(TradeCommit.address(proposal));
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
        return Optional.of(loadReceipt(commit.order()).filter(outcome -> outcome.proposal().equals(proposal))
                .orElseThrow(() -> new IOException("Trade proposal binding has no matching receipt")));
    }

    /**
     * Restore a confirmed receipt if its atomic snapshot exists.
     * @param order original requester-assigned identity
     * @return committed result if present
     * @throws IOException if existing data is unreadable
     */
    private Optional<TradeReceipt> loadReceipt(UUID order) throws IOException {
        try {
            return Optional.of(persistence.load(TradeReceipt.address(order)));
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
    }

    /**
     * Project only the requesting participant's side of the receipt.
     * @param receipt original committed commerce receipt
     * @param visit authorized character
     * @return original private result
     */
    private Result result(TradeReceipt receipt, Visit visit) {
        return new Result(receipt.order(), receipt.proposal(), receipt.revision(), receipt.at(),
                receipt.forOwner(visit.playerId()).orElseThrow());
    }

    /**
     * Resolve a live negotiation without releasing another participant's data.
     * @param visit calling participant
     * @param id proposal
     * @param now authoritative time
     * @return negotiation owned by this exact visit token
     * @throws IOException if a prior attempted booking cannot be reconciled
     * @throws IllegalArgumentException if no open negotiation exists for the exact visit
     */
    private Swap activeSwap(Visit visit, UUID id, Instant now) throws IOException {
        Swap swap = swaps.get(id);
        if (swap == null || !swap.contains(visit) || settled(swap)) {
            throw new IllegalArgumentException("Swap unavailable");
        }
        if (!now.isBefore(swap.until)) {
            release(swap);
            throw new IllegalArgumentException("Swap expired");
        }
        return swap;
    }

    /**
     * Resolve a commit attempt before exposing, expiring or cancelling its proposal.
     * @param swap runtime negotiation with possible committed state
     * @return whether the proposal was committed and its reservations reconciled
     * @throws IOException if the durable outcome cannot be resolved
     */
    private boolean settled(Swap swap) throws IOException {
        if (!swap.bookingUncertain) {
            return false;
        }
        if (committedTrade(swap.id).isPresent()) {
            reconcile(swap.id, null);
            return true;
        }
        swap.bookingUncertain = false;
        return false;
    }

    /**
     * Test whether an exact visit still belongs to the active directory.
     * @param visit stored proposal participant
     * @return whether that exact admission remains active
     */
    private boolean current(Visit visit) {
        try {
            visits.requireCurrent(visit);
            return true;
        } catch (IllegalStateException stale) {
            return false;
        }
    }

    /**
     * Drop exact negotiation state and both runtime reservations.
     * @param swap active or expired exchange
     */
    private void release(Swap swap) {
        swaps.remove(swap.id);
        visits.setTradeHold(swap.first, null);
        visits.setTradeHold(swap.second, null);
    }

    /**
     * Check both funds and exact whole carried pieces for one side.
     * @param terms proposed side
     * @param character durable player snapshot
     * @param wallet durable wallet
     */
    private void checkOffer(Terms terms, Player character, Wallet wallet) {
        if (terms.money() > wallet.balance()) {
            throw new IllegalArgumentException("Insufficient funds");
        }
        pieces(character, terms);
    }

    /**
     * Resolve the exact offered carried pieces without authorizing equipped or stored pieces.
     * @param player current durable player
     * @param terms immutable side
     * @return selected carried pieces in offered order
     */
    private List<ItemPiece> pieces(Player player, Terms terms) {
        return terms.pieces().stream().map(player.ownership().possessions()::carriedPiece)
                .map(TradeService::transferable).toList();
    }

    /**
     * Keep owner-bound class equipment outside direct swaps and merchant offers.
     * @param piece confirmed whole carried piece
     * @return the same piece when eligible for transfer
     * @throws IllegalArgumentException if the piece belongs to a bound starter kit
     */
    private static ItemPiece transferable(ItemPiece piece) {
        if (piece.starter() != null) {
            throw new IllegalArgumentException("Bound starter equipment cannot be traded");
        }
        return piece;
    }

    /**
     * Stage a participant's simultaneous exchange, allowing the sent pieces to free capacity.
     * @param visit exact party visit
     * @param player durable character
     * @param wallet current private wallet
     * @param sent own offer
     * @param received other offer
     * @param outgoing own removed pieces
     * @param incoming other party's pieces
     * @return staged ownership and private receipt
     */
    private Side exchange(Visit visit, Player player, Wallet wallet, Terms sent, Terms received,
                          List<ItemPiece> outgoing, List<ItemPiece> incoming) {
        var carried = new ArrayList<>(player.ownership().possessions().carried());
        carried.removeAll(outgoing);
        carried.addAll(incoming);
        long value = checkedBalance(wallet.balance(), sent.money(), received.money());
        var lines = new ArrayList<Line>();
        outgoing.forEach(item -> lines.add(line(item, Direction.GIVE, 0)));
        incoming.forEach(item -> lines.add(line(item, Direction.RECEIVE, 0)));
        return new Side(transferred(player, carried), wallet.withBalance(value),
                new Statement(visit.playerId(), lines, value, sent.money(), received.money()));
    }

    /**
     * Apply normal carrying limits, including generic objects from older inventories.
     * @param player durable player
     * @param carried staged identified pieces
     * @return new confirmed possessions with revised inventory
     */
    private Possessions transferred(Player player, List<ItemPiece> carried) {
        Possessions previous = player.ownership().possessions();
        Possessions next = previous.carried().equals(carried) ? previous : previous.transferred(carried);
        if (!player.acceptsCarriedSlots(previous, next)) {
            throw new IllegalArgumentException("Inventory has no room");
        }
        return next;
    }

    /**
     * Stage one atomic player revision based on the committed snapshot.
     * @param player durable player
     * @param items resulting ownership
     * @return detached next ownership snapshot
     */
    private Player.Ownership ownership(Player player, Possessions items) {
        return new Player.Ownership(Math.incrementExact(player.ownership().snapshotVersion()), items);
    }

    /**
     * Validate both funds and positive-long bounds in one booking.
     * @param balance current wallet
     * @param paid currency owed
     * @param received currency received
     * @return next confirmed balance
     */
    private long checkedBalance(long balance, long paid, long received) {
        if (paid > balance && paid - balance > received) {
            throw new IllegalArgumentException("Insufficient funds");
        }
        return paid <= balance ? Math.addExact(balance - paid, received) : received - (paid - balance);
    }

    /**
     * Resolve a fixed tariff for an actual item template.
     * @param market current confirmed rules
     * @param piece selected identified item
     * @return pricing rule
     */
    private Market.Rate rate(Market market, ItemPiece piece) {
        var rate = market.rates().get(piece.templateId());
        if (rate == null) {
            throw new IllegalArgumentException("Item is excluded from trade");
        }
        return rate;
    }

    /**
     * Multiply the posted rate by the exact quantity before converting to wallet units.
     * @param piece identified singleton or complete stack
     * @param tariff nonnegative amount per unit
     * @return checked total charge or proceeds for the selected piece
     * @throws ArithmeticException if the total would exceed a wallet amount
     */
    private long price(ItemPiece piece, long tariff) {
        return piece.quantity().multiply(BigInteger.valueOf(tariff)).longValueExact();
    }

    /**
     * Encode one exact displayed transfer entry.
     * @param piece item or whole stack
     * @param direction direction of transfer
     * @param price integer whole-piece amount
     * @return priced transfer line
     */
    private Line line(ItemPiece piece, Direction direction, long price) {
        return new Line(piece.pieceId(), piece.name(), piece.quantity(), direction, price);
    }

    /**
     * Derive a wallet address component from the exact player directory key.
     * @param visit admitted player
     * @return unprefixed normalized key
     */
    private String owner(Visit visit) {
        return visit.playerId().substring("player:".length());
    }

    /**
     * An explicit selection in the customer's cart.
     * @param direction buy, sell or buyback
     * @param piece exact selected identity
     */
    public record Selection(Direction direction, UUID piece) {
        /** Require an actual item and cart-compatible operation. */
        public Selection {
            Objects.requireNonNull(piece);
            if (direction != Direction.BUY && direction != Direction.SELL && direction != Direction.BUYBACK) {
                throw new IllegalArgumentException("Invalid selection action");
            }
        }
    }

    /**
     * Current public stock and the recipient's private offers.
     * @param version market snapshot version
     * @param balance personal confirmed currency
     * @param stock individually identified and priced public stock
     * @param buybacks unexpired private rights
     */
    public record Catalog(long version, long balance, List<Line> stock, List<BuybackOffer> buybacks) {
        /** Freeze this catalog. */
        public Catalog {
            stock = List.copyOf(stock);
            buybacks = List.copyOf(buybacks);
        }
    }

    /**
     * One private right at its original price.
     * @param line original piece and price
     * @param until first unavailable instant
     */
    public record BuybackOffer(Line line, Instant until) { }

    /**
     * Authorized immutable cart quote.
     * @param id exact preview identity
     * @param market original stock address
     * @param merchant contact incarnation originally observed
     * @param version confirmed stock version
     * @param until first unavailable instant
     * @param lines exact original priced entries
     * @param buybackDeadlines original expiry of each selected private grant
     * @param balance balance if confirmed
     * @param paid amount the buyer pays
     * @param received amount the seller receives
     */
    public record Quote(UUID id, String market, UUID merchant, long version, Instant until, List<Line> lines,
                        Map<UUID, Instant> buybackDeadlines, long balance, long paid, long received) {
        /** Freeze displayed lines. */
        public Quote {
            lines = List.copyOf(lines);
            buybackDeadlines = Map.copyOf(buybackDeadlines);
        }
    }

    /**
     * One whole-piece offer to a named participant.
     * @param pieces exact unique IDs currently offered
     * @param money offered currency in smallest units
     */
    public record Terms(List<UUID> pieces, long money) {
        /** Require unique whole pieces and nonnegative currency. */
        public Terms {
            pieces = List.copyOf(pieces);
            if (money < 0 || pieces.size() > LINE_LIMIT || new HashSet<>(pieces).size() != pieces.size()) {
                throw new IllegalArgumentException("Invalid trade terms");
            }
        }

        /** @return whether the side gives neither pieces nor currency */
        boolean empty() {
            return pieces.isEmpty() && money == 0;
        }
    }

    /**
     * Current private state of a direct exchange.
     * @param id proposal ID
     * @param revision current mutually visible revision
     * @param until first unavailable instant
     * @param left first participant's offered terms or empty
     * @param right second participant's offered terms or empty
     * @param leftPieces confirmed names and quantities offered by the first participant
     * @param rightPieces confirmed names and quantities offered by the second participant
     * @param leftAccepted whether the first participant consented to this revision
     * @param rightAccepted whether the second participant consented to this revision
     */
    public record Proposal(UUID id, long revision, Instant until, Optional<Terms> left, Optional<Terms> right,
                           List<Line> leftPieces, List<Line> rightPieces, boolean leftAccepted, boolean rightAccepted) {
        /** Copy the two offered sets of item details. */
        public Proposal {
            leftPieces = List.copyOf(leftPieces);
            rightPieces = List.copyOf(rightPieces);
        }

        /** @return current stage, with final confirmation still required for a ready proposal */
        public Phase phase() {
            return leftAccepted && rightAccepted ? Phase.READY : Phase.NEGOTIATING;
        }
    }

    /** Active stages before the proposal is either confirmed, cancelled or expired. */
    public enum Phase {
        /** At least one exact consent is pending. */
        NEGOTIATING,
        /** Both parties accepted the same revision and a commit can be requested. */
        READY
    }

    /**
     * Original private confirmation, usable after an interrupted response or server restart.
     * @param order requester order ID
     * @param proposal exact cart or swap
     * @param revision accepted revision or zero for an immutable cart quote
     * @param at decision time
     * @param statement recipient's private currency and item result
     */
    public record Result(UUID order, UUID proposal, long revision, Instant at, Statement statement) { }

    /**
     * Cached quote bound to the exact issuing visit and immutable preconditions.
     * @param visit original visit
     * @param quote displayed quote
     * @param selection exact intent
     * @param playerVersion player's committed snapshot version
     * @param walletVersion committed wallet version
     */
    private record Issued(Visit visit, Quote quote, List<Selection> selection, long playerVersion, long walletVersion) { }

    /**
     * Detached staged market purchase or sale.
     * @param possessions resulting character inventory
     * @param wallet resulting balance
     * @param market resulting stock and buyback rights
     * @param statement private result
     */
    private record Cart(Possessions possessions, Wallet wallet, Market market, Statement statement) { }

    /**
     * Detached result for one side of direct barter.
     * @param possessions resulting character inventory
     * @param wallet resulting balance
     * @param statement private result
     */
    private record Side(Possessions possessions, Wallet wallet, Statement statement) { }

    /** In-memory trade negotiation under the service monitor. */
    private static final class Swap {
        /** Exact unforgeable proposal ID. */
        private final UUID id;
        /** First participant. */
        private final Visit first;
        /** Second participant. */
        private final Visit second;
        /** First time the negotiation is closed. */
        private final Instant until;
        /** Revision invalidating earlier consents. */
        private long revision = 1;
        /** First side's terms. */
        private Terms left;
        /** Second side's terms. */
        private Terms right;
        /** Exact item details disclosed on the first side's revision. */
        private List<Line> leftLines = List.of();
        /** Exact item details disclosed on the second side's revision. */
        private List<Line> rightLines = List.of();
        /** A commit attempt may have completed before storage reported failure. */
        private boolean bookingUncertain;
        /** First consent. */
        private boolean leftAccepted;
        /** Second consent. */
        private boolean rightAccepted;

        /**
         * Open an empty exchange for two exact visiting participants.
         * @param id exact proposal
         * @param first initiating party
         * @param second invited party
         * @param until first invalid instant
         */
        private Swap(UUID id, Visit first, Visit second, Instant until) {
            this.id = id;
            this.first = first;
            this.second = second;
            this.until = until;
        }

        /**
         * Check exact participation.
         * @param visit visiting party
         * @return whether the party is one of the two exact tokens
         */
        private boolean contains(Visit visit) {
            return visit == first || visit == second;
        }

        /**
         * Find the other party for a known participant.
         * @param visit either participant
         * @return the counterpart
         */
        private Visit other(Visit visit) {
            return visit == first ? second : first;
        }

        /** Advance the proposal, invalidating both previous consents. */
        private void update() {
            revision = Math.incrementExact(revision);
            leftAccepted = rightAccepted = false;
        }

        /**
         * Require exact acceptance of the displayed version.
         * @param expected caller's observed revision
         */
        private void requireVersion(long expected) {
            if (revision != expected) {
                throw new IllegalArgumentException("Swap revision changed");
            }
        }

        /** @return immutable private proposal for either participant */
        private Proposal proposal() {
            return new Proposal(id, revision, until, Optional.ofNullable(left), Optional.ofNullable(right),
                    leftLines, rightLines, leftAccepted, rightAccepted);
        }
    }
}
