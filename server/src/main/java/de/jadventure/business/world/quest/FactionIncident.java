package de.jadventure.business.world.quest;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.model.world.AttributeMap;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Durable private incident in the original protected resident's area and encounter.
 *
 * <p>The character's {@link QuestBook} owns deduplication and the original permanent reputation
 * charge. Natural expiry or a confirmed payment ends only the local warrant. The original
 * record stays in the book so that later queries and retries cannot reproduce its effects.</p>
 * @param identity allocated private incident ID
 * @param target original protected resident
 * @param encounter exact fight or static resident incarnation
 * @param area original local jurisdiction
 * @param terms exact protection and restitution terms when the offence was confirmed
 * @param occurred actual simulation release time
 * @param payment original settlement receipt, if confirmed
 */
public record FactionIncident(UUID identity, UUID target, UUID encounter, AreaId area, FactionProtection terms,
                              Instant occurred, Optional<Settlement> payment) {
    /** Maximum duration of a local unsatisfied warrant. */
    private static final Duration LIFETIME = Duration.ofMinutes(15);

    /** Reject missing authorities and a receipt outside the original warrant window. */
    public FactionIncident {
        Objects.requireNonNull(identity, "incident ID");
        Objects.requireNonNull(target, "resident");
        Objects.requireNonNull(encounter, "encounter");
        Objects.requireNonNull(area, "area");
        Objects.requireNonNull(terms, "terms");
        Instant deadline = occurred.plus(LIFETIME);
        if (payment.filter(receipt -> receipt.amount() != terms.restitution() || receipt.at().isBefore(occurred)
                || !receipt.at().isBefore(deadline)).isPresent()) {
            throw new IllegalArgumentException("Invalid original restitution");
        }
    }

    /** {@return the exclusive deadline of the original warrant} */
    public Instant until() {
        return occurred.plus(LIFETIME);
    }

    /**
     * Check whether this exact local warrant is still in force.
     * @param now authoritative decision time
     * @return whether the incident is in its payable window and has no receipt
     */
    public boolean active(Instant now) {
        return payment.isEmpty() && !now.isBefore(occurred) && now.isBefore(until());
    }

    /**
     * Stage the settlement separately from permanent standing.
     * @param order exact mutation and lookup identity
     * @param offer preview that authorized this exact payment
     * @param now authoritative decision time of the booking
     * @return new incident with the original receipt
     */
    public FactionIncident settle(UUID order, UUID offer, Instant now) {
        if (!active(now)) {
            throw new IllegalArgumentException("Local incident unavailable");
        }
        return new FactionIncident(identity, target, encounter, area, terms, occurred,
                Optional.of(new Settlement(order, offer, now, terms.restitution())));
    }

    /** {@return the private incident and its optional original receipt for the character's book} */
    public AttributeMap attributes() {
        var attributes = new LinkedHashMap<String, Object>();
        attributes.put("id", identity.toString());
        attributes.put("target", target.toString());
        attributes.put("encounter", encounter.toString());
        attributes.put("area", area.value());
        attributes.put("terms", terms.attributes());
        attributes.put("occurred", occurred.toString());
        payment.ifPresent(receipt -> attributes.put("payment", receipt.attributes()));
        return new AttributeMap(attributes);
    }

    /**
     * Restore the complete history of a single incident.
     * @param attributes saved character-owned incident fields
     * @return exact incident and any confirmed payment
     */
    public static FactionIncident read(AttributeMap attributes) {
        return new FactionIncident(uuid(attributes, "id"), uuid(attributes, "target"), uuid(attributes, "encounter"),
                new AreaId(attributes.require("area", String.class)),
                FactionProtection.read(attributes.require("terms", AttributeMap.class)),
                Instant.parse(attributes.require("occurred", String.class)), attributes.values().containsKey("payment")
                ? Optional.of(Settlement.read(attributes.require("payment", AttributeMap.class))) : Optional.empty());
    }

    /**
     * Restore a canonical UUID from one incident attribute.
     * @param attributes saved incident or payment fields
     * @param key exact attribute key
     * @return validated UUID
     */
    private static UUID uuid(AttributeMap attributes, String key) {
        String text = attributes.require(key, String.class);
        UUID id = UUID.fromString(text);
        if (!id.toString().equals(text)) {
            throw new IllegalArgumentException("Invalid local incident identity: " + key);
        }
        return id;
    }

    /**
     * Original private receipt confirmed atomically with the currency debit.
     * @param order mutation and lookup UUID
     * @param offer exact preview authorized by the owner
     * @param at decision time
     * @param amount actual minor units charged
     */
    public record Settlement(UUID order, UUID offer, Instant at, long amount) {
        /** Validate tokens and amounts before the receipt can be saved. */
        public Settlement {
            Objects.requireNonNull(order, "order");
            Objects.requireNonNull(offer, "offer");
            Objects.requireNonNull(at, "settlement time");
            if (amount < 0) {
                throw new IllegalArgumentException("Invalid restitution amount");
            }
        }

        /** {@return the confirmed payment without any other character's facts} */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("order", order.toString(), "offer", offer.toString(), "at", at.toString(), "amount", amount));
        }

        /**
         * Restore the original receipt on its incident.
         * @param attributes persisted receipt fields
         * @return validated receipt
         */
        private static Settlement read(AttributeMap attributes) {
            return new Settlement(uuid(attributes, "order"), uuid(attributes, "offer"),
                    Instant.parse(attributes.require("at", String.class)),
                    attributes.require("amount", java.math.BigInteger.class).longValueExact());
        }
    }
}
