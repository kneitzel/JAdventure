package de.jadventure.business.world.travel;

import de.jadventure.business.world.quest.VisitorCondition;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Authored public-route terms applied by the single-server travel workflow.
 *
 * <p>These terms are embedded in the exit's map attributes. A preview chooses the first available
 * named arrival in authored order. Its confirmation reserves exactly that choice while the usual
 * travel authority checks the same visit and publishes the change after committing.</p>
 * @param price nonnegative fare in minor currency units
 * @param condition optional directed faction condition for the traveler
 * @param groupRequired whether the traveler must have a current confirmed group
 * @param capacity maximum concurrent destination visits, zero for the ordinary arrival-cell check alone
 * @param alternatives authored alternative entries in their fallback order
 */
public record Passage(long price, Optional<VisitorCondition> condition, boolean groupRequired, int capacity,
                      List<String> alternatives) {
    /** Maximum allowed fallback entries in one authored exit. */
    private static final int ALTERNATIVES_LIMIT = 8;
    /** Maximum configurable concurrent visits per destination. */
    private static final int CAPACITY_LIMIT = 1_000;

    /** Check paid and conditional route terms before publishing the map. */
    public Passage {
        Objects.requireNonNull(condition, "condition");
        alternatives = List.copyOf(alternatives);
        if (price < 0 || capacity < 0 || capacity > CAPACITY_LIMIT || alternatives.size() > ALTERNATIVES_LIMIT
                || alternatives.stream().distinct().count() != alternatives.size()
                || alternatives.stream().anyMatch(name -> !name.matches("[a-z0-9][a-z0-9_-]*"))) {
            throw new IllegalArgumentException("Invalid public passage terms");
        }
    }

    /** {@return embedded attributes including only the optional condition when it is present} */
    public AttributeMap attributes() {
        var stored = new LinkedHashMap<String, Object>(Map.of("price", price, "groupRequired", groupRequired,
                "capacity", capacity, "alternatives", alternatives));
        condition.ifPresent(value -> stored.put("condition", value.attributes()));
        return new AttributeMap(stored);
    }

    /**
     * Restore and validate the terms of a specific authored exit.
     * @param attributes saved passage terms within the parent map
     * @return checked fare, access constraints and ordered alternative destinations
     */
    public static Passage read(AttributeMap attributes) {
        return new Passage(attributes.require("price", BigInteger.class).longValueExact(),
                attributes.values().containsKey("condition")
                        ? Optional.of(VisitorCondition.read(attributes.require("condition", AttributeMap.class))) : Optional.empty(),
                attributes.require("groupRequired", Boolean.class), attributes.require("capacity", BigInteger.class).intValueExact(),
                attributes.requireList("alternatives", String.class));
    }
}
