package de.jadventure.business.world.dungeon;

import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Authored rules for an optional boss encounter on one private-run stage.
 *
 * <p>The existing run entrance remains the route into the instance. A local encounter closes
 * its single shared gate while its attempt is active. The server captures the selected rule in
 * {@link InstanceRun.Attempt}, so a saved attempt retains its reset policy and summon order.</p>
 *
 * @param access how an active attempt limits entry
 * @param gate exact shared map gate for local access, empty for an open or instance-wide encounter
 * @param bounds inclusive battle footprint when configured
 * @param reset how to recover a boss encounter without completing its stage
 * @param quietSeconds uninterested time before the original attempt resets
 * @param summons ordered bounded summon tree, with parents declared before their descendants
 * @param rewardBudget maximum experience bonus contributed by defeated eligible summons to the original boss victory
 */
public record BossEncounter(Access access, String gate, Optional<Bounds> bounds, Reset reset, int quietSeconds,
                            List<Summon> summons, int rewardBudget) {
    /** Closed fields accepted on an authored encounter or a captured attempt rule. */
    private static final Set<String> FIELDS = Set.of("access", "gate", "bounds", "reset", "quietSeconds", "summons", "rewardBudget");
    /** Maximum size of one bounded encounter-owned summons tree. */
    private static final int SUMMON_LIMIT = 12;

    /**
     * Validate the access mode, finite durations, summon order and total optional reward before publishing.
     * @throws IllegalArgumentException if the settings are incompatible or a bound is exceeded
     */
    public BossEncounter {
        java.util.Objects.requireNonNull(access, "encounter.access");
        java.util.Objects.requireNonNull(reset, "encounter.reset");
        java.util.Objects.requireNonNull(bounds, "encounter.bounds");
        summons = List.copyOf(summons);
        if (access == Access.LOCAL ? gate.isEmpty() || bounds.isEmpty() : !gate.isEmpty()) {
            throw new IllegalArgumentException("encounter.gate and encounter.bounds are required together for local access");
        }
        if (!gate.isEmpty()) {
            requireKey(gate, "encounter.gate");
        }
        if (quietSeconds < 1 || quietSeconds > 120 || summons.size() > SUMMON_LIMIT || rewardBudget < 0 || rewardBudget > 1_000) {
            throw new IllegalArgumentException("Invalid encounter.quietSeconds, encounter.summons or encounter.rewardBudget");
        }
        var known = new HashSet<String>();
        var cells = new HashSet<Cell>();
        for (var summon : summons) {
            if ((!summon.parent().isEmpty() && !known.contains(summon.parent())) || !known.add(summon.id())
                    || !cells.add(summon.home()) || bounds.filter(box -> !box.contains(summon.home())).isPresent()) {
                throw new IllegalArgumentException("Invalid encounter.summons." + summon.id() + " parent, home or identity");
            }
        }
        if (summons.stream().mapToInt(Summon::experience).sum() > rewardBudget) {
            throw new IllegalArgumentException("encounter.summons experience exceeds encounter.rewardBudget");
        }
    }

    /**
     * Check the configured footprint without assigning any movement or damage authority.
     * @param cell confirmed terrain position
     * @return whether the position belongs to the battle area
     */
    public boolean contains(Cell cell) {
        return bounds.map(value -> value.contains(cell)).orElse(true);
    }

    /**
     * Validate the encounter against its single current authored map and shared door model.
     * @param map current offline definition for the private instance
     * @param home original authored boss location
     * @param personalGate whether the named gate is available as a personal door
     * @throws IllegalArgumentException if the bounds, gate or summon cell does not belong to this map
     */
    public void validateMap(de.jadventure.business.world.area.Map map, Cell home, java.util.function.Predicate<String> personalGate) {
        if (!gate.isEmpty() && (!map.gates().containsKey(gate) || personalGate.test(gate))) {
            throw new IllegalArgumentException("encounter.gate must identify a shared gate in the current map");
        }
        if (!contains(home) || bounds.filter(box -> box.x() + box.width() > map.width()
                || box.y() + box.height() > map.height()).isPresent()) {
            throw new IllegalArgumentException("encounter.bounds must fit the current map and contain the boss");
        }
        var encounterGate = map.gates().get(gate);
        if (encounterGate != null && map.itemPlacements().stream().anyMatch(item -> item.position().equals(encounterGate))) {
            throw new IllegalArgumentException("encounter.gate must be clear of authored find sites");
        }
        for (var spawn : summons) {
            if (spawn.home().equals(encounterGate)) {
                throw new IllegalArgumentException("encounter.summons." + spawn.id() + ".home must differ from encounter.gate");
            }
            if (!map.terrain().isWalkable(spawn.home()) || map.npcPlacements().stream()
                    .anyMatch(placement -> placement.position().equals(spawn.home()))) {
                throw new IllegalArgumentException("encounter.summons." + spawn.id() + ".home must be walkable and independent");
            }
        }
    }

    /** {@return embedded settings saved with the authored stage and the open attempt} */
    AttributeMap attributes() {
        var fields = new LinkedHashMap<String, Object>(Map.of("access", access.name(), "gate", gate, "reset", reset.name(),
                "quietSeconds", quietSeconds, "summons", summons.stream().map(Summon::attributes).toList(), "rewardBudget", rewardBudget));
        bounds.ifPresent(value -> fields.put("bounds", value.attributes()));
        return new AttributeMap(fields);
    }

    /**
     * Restore configured encounter settings before entering or reconstructing a private run.
     * @param map exact authored or captured encounter settings
     * @return checked settings from these attributes
     * @throws IllegalArgumentException if the mode, field or stored values are invalid
     */
    static BossEncounter read(AttributeMap map) {
        if (!FIELDS.containsAll(map.values().keySet())) {
            throw new IllegalArgumentException("Unknown encounter fields " + map.values().keySet().stream()
                    .filter(key -> !FIELDS.contains(key)).sorted().toList());
        }
        return new BossEncounter(Access.valueOf(map.require("access", String.class)),
                map.values().containsKey("gate") ? map.require("gate", String.class) : "",
                map.values().containsKey("bounds") ? Optional.of(Bounds.read(map.require("bounds", AttributeMap.class))) : Optional.empty(),
                Reset.valueOf(map.require("reset", String.class)), number(map, "quietSeconds"),
                map.values().containsKey("summons") ? map.requireList("summons", AttributeMap.class).stream().map(Summon::read).toList() : List.of(),
                map.values().containsKey("rewardBudget") ? number(map, "rewardBudget") : 0);
    }

    /**
     * Require an integer that fits the supported authored representation.
     * @param attributes owner of the numeric field
     * @param field field to decode
     * @return checked integer from the authored definition
     */
    private static int number(AttributeMap attributes, String field) {
        try {
            return attributes.require(field, BigInteger.class).intValueExact();
        } catch (ArithmeticException tooLarge) {
            throw new IllegalArgumentException("Invalid encounter." + field, tooLarge);
        }
    }

    /**
     * Check a stable map or summon key before including it in an encounter.
     * @param key exact stored or authored key
     * @param field corresponding field path
     */
    private static void requireKey(String key, String field) {
        if (!key.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
            throw new IllegalArgumentException("Invalid " + field);
        }
    }

    /** Scope affected by the single active attempt. */
    public enum Access {
        /** Retain ordinary gates and available run seats. */
        OPEN,
        /** Close only this encounter's configured shared map gate. */
        LOCAL,
        /** Block new participants while permitting original bound members to resume. */
        INSTANCE
    }

    /** Recovery after an encounter has no eligible participant. */
    public enum Reset {
        /** Return the original boss body to its configured home. */
        RETURN,
        /** Reset the original boss and its existing owned summoned bodies. */
        RESET,
        /** Recreate the boss at the same authored placement and discard the old summon tree. */
        RECREATE
    }

    /**
     * Rectangular part of the current playable map eligible to host the battle.
     * @param x first column
     * @param y first row
     * @param width number of covered columns
     * @param height number of covered rows
     */
    public record Bounds(int x, int y, int width, int height) {
        /** Check positive dimensions and nonnegative origin. */
        public Bounds {
            if (x < 0 || y < 0 || width < 1 || height < 1 || (long) x + width > Integer.MAX_VALUE
                    || (long) y + height > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid encounter.bounds");
            }
        }

        /**
         * Resolve membership with an inclusive origin and an exclusive outer edge.
         * @param cell confirmed map position
         * @return whether the cell lies within these bounds
         */
        public boolean contains(Cell cell) {
            return cell.x() >= x && cell.x() < x + width && cell.y() >= y && cell.y() < y + height;
        }

        /** @return original footprint as embedded attributes */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("x", x, "y", y, "width", width, "height", height));
        }

        /**
         * Decode the exact original rectangular footprint.
         * @param map saved bounds
         * @return validated bounds in map cells
         */
        private static Bounds read(AttributeMap map) {
            if (!map.values().keySet().equals(Set.of("x", "y", "width", "height"))) {
                throw new IllegalArgumentException("Invalid encounter.bounds fields");
            }
            return new Bounds(number(map, "x"), number(map, "y"), number(map, "width"), number(map, "height"));
        }
    }

    /**
     * One private named summoned position and its bounded optional contribution to the boss payout.
     * @param id stable configuration key within this encounter
     * @param template reusable NPC definition selected by the author
     * @param home checked entry and retreat position for this summoned body
     * @param parent predecessor key, empty when the delay starts with the original boss attempt
     * @param afterSeconds delay from the actual parent's confirmed appearance or the attempt start
     * @param experience maximum contribution to the original boss reward for a confirmed defeat of this body
     */
    public record Summon(String id, String template, Cell home, String parent, int afterSeconds, int experience) {
        /** Check identity, authored coordinates, delay and individual budget. */
        public Summon {
            requireKey(id, "encounter.summons.id");
            if ((!parent.isEmpty() && !parent.matches("[a-z0-9][a-z0-9_-]{0,62}"))
                    || !template.matches("npc:[a-z0-9][a-z0-9_-]*") || home.x() < 0 || home.y() < 0
                    || afterSeconds < 0 || afterSeconds > 120 || experience < 0 || experience > 1_000) {
                throw new IllegalArgumentException("Invalid encounter.summons." + id);
            }
        }

        /** @return original summon definition as embedded attributes */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("id", id, "template", template, "home", home.attributes(), "parent", parent,
                    "afterSeconds", afterSeconds, "experience", experience));
        }

        /**
         * Restore the declared edge in a finite summon chain.
         * @param map saved spawn data
         * @return validated summon plan
         */
        private static Summon read(AttributeMap map) {
            if (!Set.of("id", "template", "home", "parent", "afterSeconds", "experience").containsAll(map.values().keySet())) {
                throw new IllegalArgumentException("Unknown encounter.summons field");
            }
            return new Summon(map.require("id", String.class), map.require("template", String.class),
                    Cell.read(map.require("home", AttributeMap.class)),
                    map.values().containsKey("parent") ? map.require("parent", String.class) : "", number(map, "afterSeconds"),
                    map.values().containsKey("experience") ? number(map, "experience") : 0);
        }
    }
}
