package de.jadventure.business.world.combat;

import de.jadventure.business.world.combat.CombatActions.Weapon;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Confirmed personal practice by ordinary weapon family, expressed in exact tenths.
 *
 * <p>Every family starts at 15.0. One effective use earns 0.1 up to the opponent's ceiling.
 * This value owns the arithmetic and sparse saved representation. The combat turn owns
 * eligibility and aggregates one qualifying use per character and family in a step.
 * Each order with an increase is recorded with those ranks, so a saved release receipt
 * cannot earn another increase after recovery.</p>
 */
public final class WeaponPractice {
    /** Common initial value, including saves made before this attribute existed. */
    private static final int INITIAL = 150;
    /** Maximum practice value any opponent can grant. */
    private static final int CAP = 1_000;
    /** Additional tenths of practice supported by each opponent level. */
    private static final int PER_LEVEL = 20;
    /** Shared value with no changes from any family's initial rank. */
    private static final WeaponPractice BASELINE = new WeaponPractice(Map.of(), Set.of());

    /** Explicitly learned values above the shared initial rank. */
    private final Map<Weapon, Integer> learned;
    /** Original order IDs for confirmed increases, bounded by the maximum total advancement. */
    private final Set<UUID> orders;

    /**
     * Construct a detached value after applying the training or restoration rules.
     * @param learned explicit ranks above the initial value
     * @param orders unique original requests that improved those ranks
     */
    private WeaponPractice(Map<Weapon, Integer> learned, Set<UUID> orders) {
        this.learned = Map.copyOf(learned);
        this.orders = Set.copyOf(orders);
    }

    /** {@return the initial rank for every available family} */
    public static WeaponPractice baseline() {
        return BASELINE;
    }

    /**
     * Restore the character's sparse collection of learned ranks.
     * @param attributes saved values keyed by registered family name
     * @return detached practice with implicit initial values for missing families
     * @throws IllegalArgumentException if a family, its persisted rank or an original order is invalid
     * @throws ArithmeticException if a stored rank exceeds the integer range
     */
    public static WeaponPractice read(AttributeMap attributes) {
        var values = attributes.require("ranks", AttributeMap.class);
        var ranks = new EnumMap<Weapon, Integer>(Weapon.class);
        for (String key : values.values().keySet()) {
            int rank = values.require(key, BigInteger.class).intValueExact();
            if (rank <= INITIAL || rank > CAP) {
                throw new IllegalArgumentException("Invalid stored weapon practice for " + key);
            }
            ranks.put(Weapon.valueOf(key), rank);
        }
        var orders = new TreeSet<UUID>();
        for (String value : attributes.requireList("orders", String.class)) {
            UUID order = UUID.fromString(value);
            if (!order.toString().equals(value) || !orders.add(order)) {
                throw new IllegalArgumentException("Invalid stored weapon practice order");
            }
        }
        int increases = ranks.values().stream().mapToInt(rank -> rank - INITIAL).sum();
        if (orders.size() > increases || ranks.isEmpty() != orders.isEmpty()) {
            throw new IllegalArgumentException("Stored weapon practice does not match its original orders");
        }
        return ranks.isEmpty() ? BASELINE : new WeaponPractice(ranks, orders);
    }

    /**
     * Read the confirmed value of a family independently of the current equipment.
     * @param weapon ordinary weapon family
     * @return displayed rank in tenths
     */
    public int rank(Weapon weapon) {
        return learned.getOrDefault(weapon, INITIAL);
    }

    /**
     * Apply a once-per-family set of effective uses from one confirmed ordinary weapon order.
     * @param order exact original request
     * @param opponents highest eligible level that took life from each participating family
     * @return updated practice or the same object when the order is a retry or the ceilings prevent an increase
     */
    public WeaponPractice advance(UUID order, Map<Weapon, Integer> opponents) {
        if (opponents.isEmpty() || contains(order)) {
            return this;
        }
        var ranks = new EnumMap<Weapon, Integer>(Weapon.class);
        ranks.putAll(learned);
        opponents.forEach((weapon, level) -> {
            int current = rank(weapon);
            long limit = Math.min(CAP, INITIAL + (long) PER_LEVEL * level);
            if (current < limit) {
                ranks.put(weapon, current + 1);
            }
        });
        if (ranks.equals(learned)) {
            return this;
        }
        var confirmed = new TreeSet<>(orders);
        confirmed.add(order);
        return new WeaponPractice(ranks, confirmed);
    }

    /**
     * Check whether this exact order already earned a confirmed increase.
     * @param order original request UUID
     * @return whether the receipt is retained with the saved practice
     */
    public boolean contains(UUID order) {
        return orders.contains(order);
    }

    /** {@return the immutable ranks of all registered families for the owning player} */
    public Map<String, Integer> ranks() {
        var ranks = new LinkedHashMap<String, Integer>();
        for (Weapon weapon : Weapon.values()) {
            ranks.put(weapon.name(), rank(weapon));
        }
        return Map.copyOf(ranks);
    }

    /** {@return learned ranks and the original increasing order UUIDs for the owning player snapshot} */
    public AttributeMap attributes() {
        var attributes = new LinkedHashMap<String, Object>();
        for (Weapon weapon : Weapon.values()) {
            if (learned.containsKey(weapon)) {
                attributes.put(weapon.name(), learned.get(weapon));
            }
        }
        return new AttributeMap(Map.of("ranks", new AttributeMap(attributes),
                "orders", orders.stream().sorted().map(UUID::toString).toList()));
    }
}
