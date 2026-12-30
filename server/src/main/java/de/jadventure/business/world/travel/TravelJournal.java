package de.jadventure.business.world.travel;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;

import java.time.Instant;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistent append-only list of successful journeys for one canonical player address.
 *
 * <p>The journal is the original success record for a character's ordinary travel.
 * {@link #receipt(UUID)} recovers a confirmed command by order ID. {@link #append(Receipt)}
 * stages the location and routing information for the exact accepted journey. Later
 * movement is recorded separately in the player snapshot.</p>
 */
public final class TravelJournal extends GameObject {
    /** Ordered decisions, with exactly one receipt per order UUID. */
    @ManualAttributes({"receipts", "snapshotVersion"})
    private final List<Receipt> receipts;

    /**
     * Start a journal for a player who has never travelled.
     * @param player canonical player snapshot key without its prefix
     */
    public TravelJournal(String player) {
        this(player, List.of());
    }

    /**
     * Restore the journal from Attributes without loading either end of a journey.
     * @param attributes saved history
     * @throws IllegalArgumentException if the saved decisions or their snapshot version are inconsistent
     * @throws ArithmeticException if saved positions or snapshot version overflow
     */
    @RestoreConstructor
    TravelJournal(Attributes attributes) {
        this(attributes.require("name", String.class), attributes.map().requireList("receipts", AttributeMap.class)
                .stream().map(Receipt::read).toList());
        if (attributes.map().snapshotVersion() != receipts.size()) {
            throw new IllegalArgumentException("Invalid travel journal version");
        }
    }

    /**
     * Hold a validated or newly staged journal.
     * @param player canonical player snapshot key
     * @param receipts ordered successful journeys
     * @throws IllegalArgumentException if an order occurs twice
     */
    private TravelJournal(String player, List<Receipt> receipts) {
        super(player);
        var ids = new HashSet<UUID>();
        for (Receipt receipt : receipts) {
            if (!ids.add(receipt.order().id())) {
                throw new IllegalArgumentException("Duplicate receipt in travel journal");
            }
        }
        this.receipts = List.copyOf(receipts);
    }

    /**
     * Query the immutable decision for this order, independent of the current visit.
     * @param id original order identity
     * @return successful decision, if booked
     */
    public Optional<Receipt> receipt(UUID id) {
        return receipts.stream().filter(receipt -> receipt.order().id().equals(id)).findFirst();
    }

    /** @return most recent confirmed arrival, if any */
    public Optional<Receipt> latest() {
        return receipts.isEmpty() ? Optional.empty() : Optional.of(receipts.getLast());
    }

    /**
     * Stage the next decision without changing the saved journal.
     * @param receipt new successful decision
     * @return journal with the next snapshot version
     * @throws IllegalArgumentException if the order already has a decision
     */
    public TravelJournal append(Receipt receipt) {
        var next = new ArrayList<>(receipts);
        next.add(receipt);
        return new TravelJournal(name(), next);
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("receipts", receipts.stream().map(Receipt::attributes).toList());
        attributes.put(AttributeMap.SNAPSHOT_VERSION, receipts.size());
    }

    /**
     * Exact client order. The source survives reconnects and disambiguates same-named exits.
     * @param id client-assigned request UUID
     * @param source expected public source area
     * @param transition authored exit name at the source
     * @param journey authorized route kind
     */
    public record Order(UUID id, AreaId source, String transition, Journey journey) {
        /**
         * Construct the established public-zone order.
         * @param id stable requested UUID
         * @param source expected public source area
         * @param transition authored exit key
         */
        public Order(UUID id, AreaId source, String transition) {
            this(id, source, transition, Journey.PUBLIC);
        }

        /**
         * Validate an explicitly addressed transfer within its authorized kind.
         * @throws IllegalArgumentException if the kind contradicts the source or the name is invalid
         * @throws NullPointerException if a required value is absent
         */
        public Order {
            Objects.requireNonNull(id, "travel order ID");
            Objects.requireNonNull(journey, "journey kind");
            if (source.zoneMapId().isEmpty() != (journey == Journey.PRIVATE_RETURN) || !transition.matches("[a-z0-9][a-z0-9_-]*")) {
                throw new IllegalArgumentException("Invalid travel exit");
            }
        }
    }

    /** Authorization kinds used by one shared exact-travel journal. */
    public enum Journey {
        /** Established route between two public zones. */
        PUBLIC,
        /** Entry from an authored public entrance into a bound private run. */
        PRIVATE_ENTRY,
        /** Return from an exact instance to the character's last entrance point. */
        PRIVATE_RETURN
    }

    /**
     * Durable result of a successful journey, separate from the player's later movement.
     * @param order original intent
     * @param arrival confirmed destination and checked arrival cell
     * @param decidedAt authoritative decision time
     * @param passage the exact quoted departure and fare of a configured local route, if applicable
     */
    public record Receipt(Order order, PlayerLocation arrival, Instant decidedAt, Optional<PassageBooking> passage) {
        /**
         * Preserve the receipt format for free journeys, private transfers and cross-node orders.
         * @param order confirmed original intent
         * @param arrival confirmed destination and arrival cell
         * @param decidedAt authoritative decision time
         */
        public Receipt(Order order, PlayerLocation arrival, Instant decidedAt) {
            this(order, arrival, decidedAt, Optional.empty());
        }

        /**
         * Bind the original order to a valid distinct destination.
         * @throws IllegalArgumentException if the destination repeats the source or conflicts with the journey kind
         * @throws NullPointerException if a required value is absent
         */
        public Receipt {
            Objects.requireNonNull(decidedAt, "decision time");
            Objects.requireNonNull(passage, "passage booking");
            if (arrival.areaId().equals(order.source()) || arrival.areaId().zoneMapId().isEmpty() != (order.journey() == Journey.PRIVATE_ENTRY)) {
                throw new IllegalArgumentException("Invalid travel arrival");
            }
            if (passage.filter(booking -> order.journey() != Journey.PUBLIC || !booking.departure().areaId().equals(order.source())).isPresent()) {
                throw new IllegalArgumentException("Invalid quoted departure");
            }
        }

        /**
         * Restore an independent receipt from the travel journal.
         * @param saved stored order and arrival
         * @return exact stored decision
         * @throws IllegalArgumentException if an identity or saved position is invalid
         */
        private static Receipt read(AttributeMap saved) {
            return new Receipt(new Order(UUID.fromString(saved.require("request", String.class)),
                    new AreaId(saved.require("source", String.class)), saved.require("transition", String.class),
                    Journey.valueOf((String) saved.values().getOrDefault("journey", Journey.PUBLIC.name()))),
                    PlayerLocation.read(saved.require("arrival", AttributeMap.class)),
                    Instant.parse(saved.require("decidedAt", String.class)), saved.values().containsKey("passage")
                    ? Optional.of(PassageBooking.read(saved.require("passage", AttributeMap.class))) : Optional.empty());
        }

        /** @return serialized order and confirmed destination */
        private AttributeMap attributes() {
            var stored = new LinkedHashMap<String, Object>(Map.of("request", order.id().toString(), "source", order.source().value(),
                    "transition", order.transition(), "journey", order.journey().name(), "arrival", arrival.attributes(),
                    "decidedAt", decidedAt.toString()));
            passage.ifPresent(value -> stored.put("passage", value.attributes()));
            return new AttributeMap(stored);
        }
    }

    /**
     * Original privately observable terms of a paid or conditional local departure.
     * @param sourceVisit exact previous admission identity for original receipt correlation
     * @param departure confirmed departure location when the booking ran
     * @param entry exact named arrival taken from the preview
     * @param alternative whether the chosen named entry was a configured fallback
     * @param fare checked minor currency debit included in the atomic booking
     */
    public record PassageBooking(UUID sourceVisit, PlayerLocation departure, String entry, boolean alternative, long fare) {
        /** Reject an invalid source, entry or fare before it can enter the original receipt. */
        public PassageBooking {
            Objects.requireNonNull(sourceVisit, "source visit");
            Objects.requireNonNull(departure, "departure");
            if (fare < 0 || !entry.matches("[a-z0-9][a-z0-9_-]*")) {
                throw new IllegalArgumentException("Invalid confirmed passage");
            }
        }

        /** {@return embedded private payment and original route terms} */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("sourceVisit", sourceVisit.toString(), "departure", departure.attributes(),
                    "entry", entry, "alternative", alternative, "fare", fare));
        }

        /**
         * Restore the immutable adjunct to a configured local route's original receipt.
         * @param saved stored authorization and payment details
         * @return the checked passage result
         */
        private static PassageBooking read(AttributeMap saved) {
            return new PassageBooking(UUID.fromString(saved.require("sourceVisit", String.class)),
                    PlayerLocation.read(saved.require("departure", AttributeMap.class)), saved.require("entry", String.class),
                    saved.require("alternative", Boolean.class), saved.require("fare", BigInteger.class).longValueExact());
        }
    }
}
