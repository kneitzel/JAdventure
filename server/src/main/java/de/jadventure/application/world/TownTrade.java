package de.jadventure.application.world;

import de.jadventure.business.world.quest.FactionIncident;
import de.jadventure.facade.game.client.protocol.LocalIncident;

import de.jadventure.application.world.PersonalViews.Session;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.trade.TradeReceipt.Direction;
import de.jadventure.business.world.trade.TradeReceipt.Line;
import de.jadventure.facade.game.client.protocol.MarketExchange;
import de.jadventure.facade.game.client.protocol.MarketLine;
import de.jadventure.facade.game.client.protocol.MarketSelection;
import de.jadventure.facade.game.client.protocol.SwapExchange;
import de.jadventure.facade.game.client.protocol.SwapItem;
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
            case INCIDENTS -> trades.incidents(visit, now).stream().map(TownTrade::incident).forEach(response::addIncidents);
            case PREVIEW_RESTITUTION -> {
                var contact = contact(session, request.getMerchant());
                var quote = trades.previewRestitution(visit, contact.market(), contact.npc(),
                        UUID.fromString(request.getIncidentId()), now);
                response.setQuote(quote.id().toString()).setUntilMs(quote.until().toEpochMilli())
                        .setPaid(quote.incident().terms().restitution()).setRestitution(incident(quote.incident()));
            }
            case CONFIRM_RESTITUTION -> response.setRestitution(incident(trades.confirmRestitution(visit,
                    UUID.fromString(request.getQuote()), UUID.fromString(request.getOrder()), now)));
            case RESTITUTION_RECEIPT -> response.setRestitution(incident(trades.restitutionReceipt(visit,
                    UUID.fromString(request.getOrder())).orElseThrow(TownTrade::unavailable)));
            default -> throw unavailable();
        }
        return response.build();
    }

    /**
     * Dispatch one directed trade action through the ordinary visit, holdings and receipt authority.
     * @param visit exact authenticated character
     * @param session current recipient observation
     * @param request checked generated swap intent
     * @param now authoritative decision time
     * @return bounded private proposal or original booked payment
     * @throws IOException if approved holdings or the durable decision cannot be read or booked
     * @throws IllegalArgumentException if the target, shape, version or exact ownership is unavailable
     */
    public SwapExchange swap(Visit visit, Session session, SwapExchange request, Instant now) throws IOException {
        var fields = switch (request.getCommand()) {
            case STATUS -> Set.<Integer>of();
            case OPEN -> Set.of(1, 2);
            case OFFER -> Set.of(1, 3, 4, 6, 7);
            case CONSENT, CANCEL -> Set.of(1, 3, 4);
            case CONFIRM -> Set.of(1, 3, 4, 5);
            case RECEIPT -> Set.of(1, 5);
            default -> throw unavailable();
        };
        if (!session.belongsTo(visit) || !request.getUnknownFields().asMap().isEmpty() || request.getOfferedCount() > 16
                || request.getAllFields().keySet().stream().anyMatch(field -> !fields.contains(field.getNumber()))) {
            throw unavailable();
        }
        var answer = SwapExchange.newBuilder().setCommand(request.getCommand());
        switch (request.getCommand()) {
            case STATUS -> { }
            case OPEN -> trades.openSwap(visit, views.tradeTarget(session, request.getParticipant()).orElseThrow(TownTrade::unavailable), now);
            case OFFER -> trades.offer(visit, exactId(request.getProposal()), request.getRevision(), new TradeService.Terms(
                    request.getOfferedList().stream().map(TownTrade::exactId).toList(), request.getMoney()), now);
            case CONSENT -> trades.consent(visit, exactId(request.getProposal()), request.getRevision(), now);
            case CANCEL -> {
                trades.cancel(visit, exactId(request.getProposal()), request.getRevision(), now);
                return answer.build();
            }
            case CONFIRM -> {
                return swapReceipt(answer, trades.confirmSwap(visit, exactId(request.getProposal()), request.getRevision(),
                        exactId(request.getOrder()), now));
            }
            case RECEIPT -> {
                return swapReceipt(answer, trades.receipt(visit, exactId(request.getOrder())).filter(result -> result.revision() > 0)
                        .orElseThrow(TownTrade::unavailable));
            }
            default -> throw unavailable();
        }
        trades.presentSwap(visit, now).ifPresent(current -> views.tradeName(session, current.counterpart())
                .ifPresent(name -> swapTerms(answer, current, name)));
        return answer.build();
    }

    /**
     * Emit only the exact selected original transfer from the caller's perspective.
     * @param answer authorized generated result
     * @param result original confirmed private decision
     * @return durable outcome for this participant
     */
    private static SwapExchange swapReceipt(SwapExchange.Builder answer, TradeService.Result result) {
        var statement = result.statement();
        answer.setBooked(true).setOrder(result.order().toString()).setProposal(result.proposal().toString())
                .setRevision(result.revision()).setMoney(statement.paid()).setTheirMoney(statement.received()).setBalance(statement.balance());
        statement.pieces().forEach(piece -> {
            if (piece.direction() == Direction.GIVE) {
                answer.addGiving(swapLine(piece));
            } else {
                answer.addReceiving(swapLine(piece));
            }
        });
        return answer.build();
    }

    /**
     * Project both offered sides with separate consent for the exact shared revision.
     * @param answer private generated reply
     * @param current currently reachable terms scoped to the participant
     * @param name public personally identified counterparty name
     */
    private static void swapTerms(SwapExchange.Builder answer, TradeService.SwapPresentation current, String name) {
        var proposal = current.proposal();
        boolean left = current.left();
        var own = left ? proposal.left() : proposal.right();
        var peer = left ? proposal.right() : proposal.left();
        answer.setProposal(proposal.id().toString()).setRevision(proposal.revision()).setUntilMs(proposal.until().toEpochMilli())
                .setCounterpart(name).setOwnTerms(own.isPresent()).setTheirTerms(peer.isPresent())
                .setOwnConsent(left ? proposal.leftAccepted() : proposal.rightAccepted())
                .setTheirConsent(left ? proposal.rightAccepted() : proposal.leftAccepted());
        own.ifPresent(terms -> answer.setMoney(terms.money()));
        peer.ifPresent(terms -> answer.setTheirMoney(terms.money()));
        (left ? proposal.leftPieces() : proposal.rightPieces()).stream().map(TownTrade::swapLine).forEach(answer::addGiving);
        (left ? proposal.rightPieces() : proposal.leftPieces()).stream().map(TownTrade::swapLine).forEach(answer::addReceiving);
    }

    /**
     * Project an identified offered whole piece without unrelated holdings or owner IDs.
     * @param line original canonical transfer line
     * @return generated exact item, label and whole quantity
     */
    private static SwapItem swapLine(Line line) {
        return SwapItem.newBuilder().setPiece(line.item().toString()).setLabel(line.label()).setUnits(line.units().toString()).build();
    }

    /**
     * Decode a generated exact original identity.
     * @param text canonical wire identity
     * @return exact UUID
     * @throws IllegalArgumentException if the binding is malformed
     */
    private static UUID exactId(String text) {
        UUID id = UUID.fromString(text);
        if (!id.toString().equals(text)) {
            throw unavailable();
        }
        return id;
    }

    /**
     * Reuse the normal merchant or directed swap authority for private comparison.
     * @param visit current authorized character
     * @param session exact personal view for merchant offers; swap authority uses its own visit tokens
     * @param merchant personally identified living contact for merchant offers
     * @param source optional exact proposal identity for direct swap instead of a merchant
     * @param version displayed proposal revision for a direct swap
     * @param piece exact item from the shown offer
     * @param buyback whether to check the caller's timed private rights
     * @param now authoritative time
     * @return the same exact piece currently held by its authorized source
     * @throws IOException if the relevant confirmed snapshots cannot be read
     * @throws IllegalArgumentException if the participant, contact or item is unavailable
     */
    public ItemPiece comparison(Visit visit, Session session, long merchant, UUID source, long version, UUID piece,
                                boolean buyback, Instant now) throws IOException {
        if (source != null) {
            return trades.comparisonSwap(visit, source, version, piece, now);
        }
        if (session == null || !session.belongsTo(visit)) {
            throw unavailable();
        }
        var contact = contact(session, merchant);
        return trades.comparisonMarket(visit, contact.market(), contact.npc(), piece, buyback, CATALOG_LIMIT, now);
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
            case INCIDENTS -> Set.of(1);
            case PREVIEW_RESTITUTION -> Set.of(1, 2, 12);
            case CONFIRM_RESTITUTION -> Set.of(1, 4, 5);
            case RESTITUTION_RECEIPT -> Set.of(1, 5);
            default -> throw unavailable();
        };
        if (!request.getUnknownFields().asMap().isEmpty() || request.getSelectionsCount() > 16
                || request.getAllFields().keySet().stream().anyMatch(field -> !allowed.contains(field.getNumber()))) {
            throw unavailable();
        }
    }

    /**
     * Project an owner's warrant or original receipt without the witness's internal identity.
     * @param row already authorized private incident
     * @return owner-only data for this response
     */
    private static LocalIncident.Builder incident(FactionIncident row) {
        var result = LocalIncident.newBuilder().setId(row.identity().toString()).setFaction(row.terms().faction())
                .setUntilMs(row.until().toEpochMilli()).setAmount(row.terms().restitution());
        row.payment().ifPresent(receipt -> result.setOrder(receipt.order().toString()).setCommittedAtMs(receipt.at().toEpochMilli()));
        return result;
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
