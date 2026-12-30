package de.jadventure.business.world.reward;

import de.jadventure.model.world.AttributeMap;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Original private decision for one collection order, saved with consumed claims and inventory.
 *
 * @param owner exact canonical recipient
 * @param order stable order UUID supplied by that owner
 * @param requested original selection, empty when requesting the oldest available claims
 * @param claimed exact original pieces delivered by this order in confirmation order
 * @param more whether eligible open claims remained immediately after confirmation
 * @param status original outcome, or a read-only unavailable result when no receipt is public to this owner
 */
public record LootBatch(String owner, UUID order, List<UUID> requested, List<UUID> claimed, boolean more, Status status) {
    /** Number of claims a single batch may consider. */
    public static final int LIMIT = 10;

    /**
     * Validate the exact immutable input and original result.
     * @throws IllegalArgumentException if the saved receipt has invalid or inconsistent identities
     */
    public LootBatch {
        Objects.requireNonNull(order);
        Objects.requireNonNull(status);
        requested = checked(requested);
        claimed = checked(claimed);
        boolean delivered = !claimed.isEmpty();
        if (!owner.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?")
                || (!requested.isEmpty() && !requested.containsAll(claimed))
                || delivered != (status == Status.APPLIED)) {
            throw new IllegalArgumentException("Invalid loot batch receipt");
        }
    }

    /**
     * Accept only a bounded set of exact original claims.
     * @param ids original request or materialized outcome
     * @return checked list in original order
     */
    public static List<UUID> checked(List<UUID> ids) {
        ids = List.copyOf(ids);
        if (ids.size() > LIMIT || new HashSet<>(ids).size() != ids.size()) {
            throw new IllegalArgumentException("Invalid loot batch selection");
        }
        return ids;
    }

    /** @return original binding and immutable result as embedded attributes */
    AttributeMap attributes() {
        return new AttributeMap(Map.of("owner", owner, "order", order.toString(),
                "requested", requested.stream().map(UUID::toString).toList(),
                "claimed", claimed.stream().map(UUID::toString).toList(), "more", more, "status", status.name()));
    }

    /**
     * Restore a confirmed private receipt without selecting, validating capacity or transferring again.
     * @param attributes saved original result
     * @return immutable original booking decision
     */
    static LootBatch read(AttributeMap attributes) {
        return new LootBatch(attributes.require("owner", String.class), UUID.fromString(attributes.require("order", String.class)),
                attributes.requireList("requested", String.class).stream().map(UUID::fromString).toList(),
                attributes.requireList("claimed", String.class).stream().map(UUID::fromString).toList(),
                attributes.require("more", Boolean.class), Status.valueOf(attributes.require("status", String.class)));
    }

    /** Original private acceptance or an explicitly unavailable result. */
    public enum Status {
        /** One or more original pieces entered inventory. */
        APPLIED,
        /** Currently eligible pieces did not fit the authorized inventory. */
        FULL,
        /** No eligible matching items or authorized original receipt were available. */
        UNAVAILABLE,
        /** This owner already used the order with a different explicit selection. */
        ORDER_MISMATCH
    }
}
