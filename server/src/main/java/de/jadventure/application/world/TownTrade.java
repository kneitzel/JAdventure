package de.jadventure.application.world;

import de.jadventure.application.world.PersonalViews.Session;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.trade.TradeReceipt.Direction;
import de.jadventure.business.world.trade.TradeReceipt.Line;
import de.jadventure.facade.game.client.protocol.MarketExchange;
import de.jadventure.facade.game.client.protocol.MarketLine;
import de.jadventure.facade.game.client.protocol.MarketSelection;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Connect generated account market commands with the authoritative merchant service.
 *
 * <p>Resolve the observed merchant reference in the issuing personal view and pass the authorized visit and merchant to
 * {@link TradeService}. The adapter translates catalog, preview, confirm and receipt operations and withdraws controls
 * associated with a visit that has ended.</p>
 */
@Singleton
public final class TownTrade {
    /** Bound each part of the market view independently of external authored stock. */
    private static final int CATALOG_LIMIT = 48;
    /** Recheck opaque resident identifiers against current personal sight. */
    private final PersonalViews views;
    /** Shared market and receipt authority. */
    private final TradeService trades;

    /**
     * Connect checked personal observations to normal cart bookings.
     * @param views private observation authority
     * @param trades confirmed commerce service
     */
    public TownTrade(PersonalViews views, TradeService trades) {
        this.views = views;
        this.trades = trades;
    }

    /**
     * Produce one private shop result for the current authorized observation.
     * @param visit current authorized character
     * @param session exact observation and player visit
     * @param request generated merchant command
     * @param now authoritative server time
     * @return bounded private response
     * @throws IOException if a catalog, balance or receipt cannot be read or booked
     * @throws IllegalArgumentException if the view, shape, quote, order or authority is invalid
     */
    public MarketExchange execute(Visit visit, Session session, MarketExchange request, Instant now) throws IOException {
        validate(request);
        if (!session.belongsTo(visit)) {
            throw unavailable();
        }
        var response = MarketExchange.newBuilder().setCommand(request.getCommand());
        switch (request.getCommand()) {
            case BROWSE -> {
                var contact = contact(session, request.getMerchant());
                var catalog = trades.browse(visit, contact.market(), contact.npc(), now);
                response.setBalance(catalog.balance()).setStockVersion(catalog.version());
                catalog.stock().stream().limit(CATALOG_LIMIT).map(TownTrade::line).forEach(response::addPieces);
                catalog.buybacks().stream().limit(CATALOG_LIMIT).forEach(offer -> response.addPieces(line(offer.line())
                        .setBuybackUntilMs(offer.until().toEpochMilli())));
            }
            case PREVIEW -> {
                var contact = contact(session, request.getMerchant());
                var selected = request.getSelectionsList().stream().map(selection -> new TradeService.Selection(
                        Direction.valueOf(selection.getDirection().name()), UUID.fromString(selection.getPiece()))).toList();
                var quote = trades.preview(visit, contact.market(), contact.npc(), selected, now);
                response.setQuote(quote.id().toString()).setUntilMs(quote.until().toEpochMilli())
                        .setStockVersion(quote.version()).setBalance(quote.balance()).setPaid(quote.paid()).setReceived(quote.received());
                quote.lines().stream().map(TownTrade::line).forEach(response::addPieces);
            }
            case CONFIRM -> decision(response, trades.confirm(visit, UUID.fromString(request.getQuote()),
                    UUID.fromString(request.getOrder()), now));
            case RECEIPT -> decision(response, trades.receipt(visit, UUID.fromString(request.getOrder()))
                    .filter(result -> result.revision() == 0).orElseThrow(TownTrade::unavailable));
            default -> throw unavailable();
        }
        return response.build();
    }

    /**
     * Withdraw only the unconfirmed cart attached to a visit that is being replaced.
     * @param visit exact previous observation authority
     */
    public void withdraw(Visit visit) {
        trades.withdrawCart(visit);
    }

    /**
     * Reject extra commands and response-only fields before touching player or shop state.
     * @param request generated merchant operation
     * @throws IllegalArgumentException if inputs or the operation are invalid
     */
    private static void validate(MarketExchange request) {
        Set<Integer> allowed = switch (request.getCommand()) {
            case BROWSE -> Set.of(1, 2);
            case PREVIEW -> Set.of(1, 2, 3);
            case CONFIRM -> Set.of(1, 4, 5);
            case RECEIPT -> Set.of(1, 5);
            default -> throw unavailable();
        };
        if (!request.getUnknownFields().asMap().isEmpty() || request.getSelectionsCount() > 16
                || request.getAllFields().keySet().stream().anyMatch(field -> !allowed.contains(field.getNumber()))) {
            throw unavailable();
        }
    }

    /**
     * Use the view only to resolve the opaque identity. The cart service rechecks live reach before use.
     * @param session exact observation
     * @param reference public opaque presentation reference
     * @return current market root and NPC incarnation, for server-side use only
     * @throws IOException if the observing visit cannot be resolved
     * @throws IllegalArgumentException if the merchant was not personally identified
     */
    private Contact contact(Session session, long reference) throws IOException {
        return views.duringNpcObservation(session, (visit, area, observed) -> {
            String map = area.zoneMapId().orElseThrow(TownTrade::unavailable);
            return observed.stream().filter(npc -> npc.reference() == reference && npc.reachable()).findFirst()
                    .map(npc -> new Contact("market/" + map.substring("map:".length()), npc.npc()))
                    .orElseThrow(TownTrade::unavailable);
        });
    }

    /**
     * Copy original confirmed amounts and identities into a private wire outcome.
     * @param response authorized reply
     * @param result durable original receipt
     */
    private static void decision(MarketExchange.Builder response, TradeService.Result result) {
        var statement = result.statement();
        response.setOrder(result.order().toString()).setQuote(result.proposal().toString()).setBalance(statement.balance())
                .setPaid(statement.paid()).setReceived(statement.received());
        statement.pieces().stream().map(TownTrade::line).forEach(response::addPieces);
    }

    /**
     * Project one public stock, private buyback or exact confirmed cart line.
     * @param item original checked line
     * @return private reply row without persistent player or NPC identity
     */
    private static MarketLine.Builder line(Line item) {
        return MarketLine.newBuilder().setSelection(MarketSelection.newBuilder()
                        .setDirection(MarketSelection.Direction.valueOf(item.direction().name())).setPiece(item.item().toString()))
                .setLabel(item.label()).setUnits(item.units().toString()).setPrice(item.price());
    }

    /** @return indistinguishable denial of an unavailable shop operation */
    private static IllegalArgumentException unavailable() {
        return new IllegalArgumentException("MARKET_UNAVAILABLE");
    }

    /**
     * Temporarily captured authoritative address and resident identity.
     * @param market persisted market associated with the current public zone
     * @param npc actual identified contact incarnation
     */
    private record Contact(String market, UUID npc) { }
}
