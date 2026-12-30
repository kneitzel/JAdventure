package de.jadventure.business.world.travel;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Exact source departure and once-only destination or refund for a cross-node public journey.
 *
 * <p>A pending record preserves the exact source, proposed destination and debited amount.
 * It carries separate reservation and recovery deadlines. {@link #complete(State, PlayerLocation)}
 * records arrival or refund as the one terminal result. Travel services load this record by
 * its order-bound address to recover a prior decision rather than booking it again.</p>
 */
@Getter
@Accessors(fluent = true)
public final class ClusterJourney extends GameObject {
    /** Canonical owner key, independent of login and transport. */
    @StoredAttribute("character")
    private final String character;
    /** Original confirmed public entrance reserved for a recovery. */
    @ManualAttributes("source")
    private final PlayerLocation source;
    /** Checked nominal destination of the original confirmed order. */
    @ManualAttributes("arrival")
    private final PlayerLocation arrival;
    /** Registry revision used when the destination reservation was booked. */
    @StoredAttribute("targetRevision")
    private final long targetRevision;
    /** Original charged amount in smallest currency units. */
    @StoredAttribute("cost")
    private final long cost;
    /** Original decision time. */
    @StoredAttribute("departedAt")
    private final Instant departedAt;
    /** Latest authorized disposition of this exact order. */
    @StoredAttribute("state")
    private final State state;
    /** Actual confirmed cell after a destination or source recovery. */
    @ManualAttributes("settledAt")
    private final Optional<PlayerLocation> settledAt;
    /** Version checked by SQL on every confirmed disposition. */
    @ManualAttributes("snapshotVersion")
    private final long version;

    /**
     * Prepare the single pending state for one paid departure.
     * @param order exact original travel order
     * @param character canonical owner
     * @param source last confirmed position
     * @param arrival checked nominal destination
     * @param targetRevision currently active target assignment revision
     * @param cost originally displayed price
     * @param departedAt original decision time
     */
    public ClusterJourney(UUID order, String character, PlayerLocation source, PlayerLocation arrival,
                          long targetRevision, long cost, Instant departedAt) {
        this(order, character, source, arrival, targetRevision, cost, departedAt, State.PENDING, Optional.empty(), 1);
    }

    /**
     * Restore a confirmed transit receipt with its original price and outcome.
     * @param attributes saved journey attributes
     * @param character saved character value
     * @param targetRevision saved targetRevision value
     * @param cost saved cost value
     * @param departedAt saved departedAt value
     * @param state saved state value
     * @throws IllegalArgumentException if the saved fields cannot describe a valid journey
     */
    @RestoreConstructor
    ClusterJourney(Attributes attributes, String character, long targetRevision, long cost, Instant departedAt, State state) {
        this(UUID.fromString(attributes.require("name", String.class)), character,
                PlayerLocation.read(attributes.require("source", AttributeMap.class)),
                PlayerLocation.read(attributes.require("arrival", AttributeMap.class)), targetRevision, cost,
                departedAt, state, Optional.ofNullable(attributes.valueOr("settledAt", AttributeMap.class,
                null)).map(PlayerLocation::read), attributes.map().snapshotVersion());
    }

    /**
     * Validate and retain the original departure across pending and settled snapshots.
     * @param order exact journey order
     * @param character canonical character key
     * @param source original departure position
     * @param arrival quoted destination position
     * @param targetRevision expected destination authority revision
     * @param cost originally debited amount
     * @param departedAt original departure time used by the recovery clock
     * @param state current disposition of the order
     * @param settledAt confirmed terminal location, if recorded
     * @param version snapshot version for the current disposition
     * @throws IllegalArgumentException if the saved identities, disposition or version are incompatible
     */
    private ClusterJourney(UUID order, String character, PlayerLocation source, PlayerLocation arrival,
                           long targetRevision, long cost, Instant departedAt, State state, Optional<PlayerLocation> settledAt, long version) {
        super(Objects.requireNonNull(order).toString());
        if (!character.matches("[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?") || targetRevision < 1 || cost < 0
                || version != (state == State.PENDING ? 1 : 2) || source.areaId().equals(arrival.areaId())
                || state == State.PENDING && settledAt.isPresent()
                || settledAt.filter(location -> !location.areaId().equals(
                        state == State.REFUNDED ? source.areaId() : arrival.areaId())).isPresent()) {
            throw new IllegalArgumentException("Invalid cluster journey");
        }
        this.character = character;
        this.source = source;
        this.arrival = arrival;
        this.targetRevision = targetRevision;
        this.cost = cost;
        this.departedAt = departedAt;
        this.state = state;
        this.settledAt = settledAt;
        this.version = version;
    }

    /** @return original exclusive destination reservation deadline */
    public Instant reservedUntil() {
        return departedAt.plusSeconds(30);
    }

    /** @return first instant at which the source may refund the original decision */
    public Instant recoverAt() {
        return departedAt.plusSeconds(60);
    }

    /** @return this order's original stored receipt address */
    public String address() {
        return "cluster-journey/" + name();
    }

    /**
     * Stage the single terminal result for this transit.
     * @param result confirmed arrival or refund
     * @param location the checked position being confirmed with this booking
     * @return detached terminal version used in the original wallet and player booking
     * @throws IllegalArgumentException if the transit is already settled
     */
    public ClusterJourney complete(State result, PlayerLocation location) {
        if (state != State.PENDING || result == State.PENDING) {
            throw new IllegalArgumentException("Journey is already decided");
        }
        return new ClusterJourney(UUID.fromString(name()), character, source, arrival, targetRevision, cost,
                departedAt, result, Optional.of(location), Math.incrementExact(version));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> values) {
        super.writeAttributes(values);
        values.put("source", source.attributes());
        values.put("arrival", arrival.attributes());
        settledAt.ifPresent(location -> values.put("settledAt", location.attributes()));
        values.put(AttributeMap.SNAPSHOT_VERSION, version);
    }

    /** Mutually exclusive states of one exact departure. */
    public enum State {
        /** The debit and source departure are confirmed and the destination has yet to settle. */
        PENDING,
        /** The destination arrival is confirmed. */
        ARRIVED,
        /** The original debit was returned as part of a return to the source area. */
        REFUNDED
    }
}
