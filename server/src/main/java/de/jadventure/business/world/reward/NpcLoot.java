package de.jadventure.business.world.reward;

import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.item.EquipmentValue.Quality;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Author-defined copper and private equipment sources for one reusable NPC template.
 *
 * <p>Each source has its own fixed chance budget. A quality draw selects a single tier or an empty result.
 * An accepted tier then selects one of its class-compatible templates using relative weights. A discarded
 * or empty draw consumes that source's opportunity. The service stores confirmed results in the original
 * {@link VictoryReceipt} before publishing them.</p>
 *
 * @param copper maximum copper divided among original eligible characters
 * @param openDragon whether a dragon admits effective hostile circles after the ordinary opening window
 * @param partyRadius direct in-area distance for eligible group's proximity share, or zero for contribution only
 * @param sources independent equipment sources in authored draw order
 * @param required exact quest delivery pieces issued independently of equipment sources
 */
public record NpcLoot(int copper, boolean openDragon, int partyRadius, List<Source> sources, List<Required> required) {
    /** Common probability denominator shared by equipment sources and the explicit empty portion. */
    public static final int MARKS = 1_000_000;
    /** Personal floor for declining all optional grades. */
    public static final int DECLINE_ALL = Quality.values().length;

    /**
     * Validate the combined policy before it may be stored in an authored template.
     * @throws IllegalArgumentException if it exceeds the number of sources or allowed payout bounds
     */
    public NpcLoot {
        sources = List.copyOf(sources);
        required = List.copyOf(required);
        if (copper < 0 || copper > MARKS || partyRadius < 0 || partyRadius > 64 || sources.size() > 8
                || sources.stream().map(Source::id).distinct().count() != sources.size()
                || required.size() > 16 || required.stream().map(Required::quest).distinct().count() != required.size()) {
            throw new IllegalArgumentException("Invalid loot.copper, loot.partyRadius or loot.sources");
        }
    }

    /**
     * Construct an authored policy with equipment and no separately issued quest delivery pieces.
     * @param copper maximum original copper payout
     * @param openDragon permission for explicitly open dragon reward circles
     * @param partyRadius direct ordinary group proximity distance
     * @param sources independent optional equipment tables
     */
    public NpcLoot(int copper, boolean openDragon, int partyRadius, List<Source> sources) {
        this(copper, openDragon, partyRadius, sources, List.of());
    }

    /**
     * Read checked authored definition data before the NPC is admitted to a publishable world.
     * @param attributes saved reward policy
     * @return detached checked policy
     */
    public static NpcLoot read(AttributeMap attributes) {
        fields(attributes, Set.of("copper", "openDragon", "partyRadius", "sources", "required"), "loot");
        return new NpcLoot(optionalNumber(attributes, "copper", "loot"), attributes.values().containsKey("openDragon")
                && attributes.require("openDragon", Boolean.class),
                optionalNumber(attributes, "partyRadius", "loot"),
                attributes.requireList("sources", AttributeMap.class).stream().map(Source::read).toList(),
                attributes.values().containsKey("required")
                        ? attributes.requireList("required", AttributeMap.class).stream().map(Required::read).toList() : List.of());
    }

    /** @return original authored policy as embedded attributes */
    public AttributeMap attributes() {
        return new AttributeMap(Map.of("copper", copper, "openDragon", openDragon, "partyRadius", partyRadius,
                "sources", sources.stream().map(Source::attributes).toList(), "required", required.stream().map(Required::attributes).toList()));
    }

    /** @return only the lightweight admission rules captured by a placed actor */
    public Access access() {
        return new Access(openDragon, partyRadius);
    }

    /**
     * One permanently claimable piece for the original witness of an active quest with this delivery item.
     * @param quest exact authored quest definition key
     * @param template reusable delivery item address
     */
    public record Required(String quest, String template) {
        /** Validate the identifiers before the world confirms their cross-references. */
        public Required {
            if (!quest.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
                throw new IllegalArgumentException("Invalid loot.required.quest");
            }
            ItemTemplate.requireId(template);
        }

        /** @return original quest and item references */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("quest", quest, "template", template));
        }

        /**
         * Restore an exact authored quest association.
         * @param attributes saved required piece
         * @return checked association
         */
        private static Required read(AttributeMap attributes) {
            fields(attributes, Set.of("quest", "template"), "loot.required");
            return new Required(attributes.require("quest", String.class), attributes.require("template", String.class));
        }
    }

    /**
     * Captured permission for late dragon circles or weighted group proximity.
     * @param openDragon permission to admit new effective dragon circles after the ordinary window
     * @param partyRadius maximum direct distance for members of an already eligible circle
     */
    public record Access(boolean openDragon, int partyRadius) {
        /** Legacy opponents require effective participation and ordinary admission timing. */
        public static final Access ORDINARY = new Access(false, 0);

        /** Validate bounds when restoring a captured policy. */
        public Access {
            if (partyRadius < 0 || partyRadius > 64 || openDragon && partyRadius != 0) {
                throw new IllegalArgumentException("Invalid captured loot access");
            }
        }

        /** @return original admission policy as embedded attributes */
        public AttributeMap attributes() {
            return new AttributeMap(Map.of("openDragon", openDragon, "partyRadius", partyRadius));
        }

        /**
         * Restore the published admission policy without reloading the full reward catalogue.
         * @param attributes saved admission fields
         * @return original checked policy
         */
        public static Access read(AttributeMap attributes) {
            return new Access(attributes.require("openDragon", Boolean.class),
                    number(attributes, "partyRadius", "lootAccess"));
        }
    }

    /**
     * Read a supplied integer or the default zero value.
     * @param attributes owning reward object
     * @param key exact numeric field
     * @param path diagnostic path for the owner
     * @return finite integer in the supported representation
     */
    private static int optionalNumber(AttributeMap attributes, String key, String path) {
        return attributes.values().containsKey(key) ? number(attributes, key, path) : 0;
    }

    /**
     * Validate a full field name even when an authored integer exceeds the representable range.
     * @param attributes owning reward object
     * @param key exact numeric field
     * @param path diagnostic path for the owner
     * @return width-checked integer
     */
    private static int number(AttributeMap attributes, String key, String path) {
        try {
            return attributes.require(key, BigInteger.class).intValueExact();
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new IllegalArgumentException("Invalid " + path + "." + key, invalid);
        }
    }

    /**
     * Reject extra input keys instead of silently publishing ignored rules.
     * @param attributes exact authored object
     * @param allowed keys checked at this level
     * @param path diagnostic path for the owner
     */
    private static void fields(AttributeMap attributes, Set<String> allowed, String path) {
        if (!allowed.containsAll(attributes.values().keySet())) {
            throw new IllegalArgumentException("Unknown " + path + " fields " + attributes.values().keySet().stream()
                    .filter(key -> !allowed.contains(key)).sorted().toList());
        }
    }

    /**
     * Independently inspectable quality table and relative templates for one piece opportunity.
     * @param id stable source key inside the NPC policy
     * @param empty explicit empty portion of the probability denominator
     * @param grades chance for every defined grade, including explicit zero
     * @param choices weighted template references for each positive grade and profession
     */
    public record Source(String id, int empty, Map<Quality, Integer> grades, List<Choice> choices) {
        /**
         * Validate completeness, marks and each positive tier's class coverage.
         * @throws IllegalArgumentException if this source can select an undefined grade or variant
         */
        public Source {
            grades = Map.copyOf(grades);
            choices = List.copyOf(choices);
            if (!id.matches("[a-z0-9][a-z0-9_-]{0,62}") || empty < 0 || grades.size() != Quality.values().length
                    || grades.values().stream().anyMatch(value -> value < 0)
                    || grades.values().stream().mapToLong(Integer::longValue).sum() + empty != MARKS
                    || choices.size() > 72 || new HashSet<>(choices).size() != choices.size()) {
                throw new IllegalArgumentException("Invalid or incomplete loot.sources." + id + " weights");
            }
            for (Quality grade : Quality.values()) {
                if (grades.get(grade) == 0) {
                    continue;
                }
                for (Profession profession : Profession.values()) {
                    if (choices.stream().noneMatch(choice -> choice.matches(profession, grade))) {
                        throw new IllegalArgumentException("Incomplete loot.sources." + id + ".choices for " + profession + " and " + grade);
                    }
                }
            }
        }

        /**
         * Roll one accepted tier and then one relative template within that tier.
         * @param profession recipient's confirmed class
         * @param floor lowest accepted grade index or {@link NpcLoot#DECLINE_ALL}
         * @param peerFloors private floors of the other recipients in the first eligible circle, empty for others
         * @param rolls original booking's random source
         * @return selected original quality and item address, empty after this source's opportunity is consumed
         */
        public Optional<Choice> roll(Profession profession, int floor, List<Integer> peerFloors, RandomGenerator rolls) {
            int mark = rolls.nextInt(MARKS);
            var chances = distribution(floor, peerFloors);
            for (Quality grade : Quality.values()) {
                mark -= chances.get(grade.ordinal());
                if (mark < 0) {
                    var variants = choices.stream().filter(choice -> choice.matches(profession, grade)).toList();
                    int choice = rolls.nextInt(variants.stream().mapToInt(Choice::weight).sum());
                    for (Choice variant : variants) {
                        choice -= variant.weight();
                        if (choice < 0) {
                            return Optional.of(variant);
                        }
                    }
                    throw new IllegalStateException("Checked loot source has no variant at the selected weight");
                }
            }
            return Optional.empty();
        }

        /**
         * Apply the personal floor and only the original circle's bounded waiver bonus.
         *
         * <p>The existing quality budget is conserved. Excluded lower grades fund improvements first.
         * Up to ten percent of a positive high tier can be shifted when its eligible circle waives lower
         * grades. Native zero chances and empty marks never create extra loot.</p>
         *
         * @param floor recipient's minimum accepted grade index
         * @param peerFloors confirmed private floors of other original circle participants
         * @return effective grade weights in standard grade order
         */
        List<Integer> distribution(int floor, List<Integer> peerFloors) {
            if (floor < 0 || floor > DECLINE_ALL || peerFloors.size() > 999
                    || peerFloors.stream().anyMatch(value -> value < 0 || value > DECLINE_ALL)) {
                throw new IllegalArgumentException("Invalid loot preference or circle size");
            }
            var accepted = new ArrayList<Integer>(Quality.values().length);
            int excluded = 0;
            for (Quality grade : Quality.values()) {
                int chance = grades.get(grade);
                if (grade.ordinal() < floor) {
                    excluded += chance;
                    chance = 0;
                }
                accepted.add(chance);
            }
            if (peerFloors.isEmpty() || floor == DECLINE_ALL) {
                return List.copyOf(accepted);
            }
            var desired = new long[Quality.values().length];
            int common = 0;
            int peers = peerFloors.size();
            for (Quality grade : Quality.values()) {
                int i = grade.ordinal();
                if (grades.get(grade) == 0) {
                    continue;
                }
                long declined = peerFloors.stream().filter(value -> value > i).count() + (floor > i ? 1 : 0);
                if (i >= Quality.GREEN.ordinal()) {
                    desired[i] = (long) accepted.get(i) * Math.min(10L * peers, 10L * declined + common * peers);
                }
                if (declined == peers + 1L) {
                    common++;
                }
            }
            adjust(accepted, desired, excluded, peers);
            return List.copyOf(accepted);
        }

        /**
         * Transfer only available marks and round cumulative proportional additions to the exact budget.
         * @param accepted mutable checked grade weights after the personal floor
         * @param desired unscaled high-tier additions
         * @param excluded weights already removed by the personal floor
         * @param peers eligible peers in the first circle
         */
        private static void adjust(List<Integer> accepted, long[] desired, int excluded, int peers) {
            long sum = java.util.Arrays.stream(desired).sum();
            if (sum == 0) {
                return;
            }
            int low = accepted.getFirst() + accepted.get(1);
            long divisor = 100L * peers;
            int budget = (int) Math.min(excluded + low, (sum + divisor / 2) / divisor);
            int debit = Math.max(0, budget - excluded);
            if (debit > 0) {
                int greyDebit = (int) (((long) accepted.getFirst() * debit + low / 2) / low);
                accepted.set(0, accepted.getFirst() - greyDebit);
                accepted.set(1, accepted.get(1) - debit + greyDebit);
            }
            long cumulative = 0;
            int paid = 0;
            for (int i = Quality.GREEN.ordinal(); i < desired.length; i++) {
                cumulative += desired[i];
                int next = (int) ((cumulative * budget + sum / 2) / sum);
                accepted.set(i, accepted.get(i) + next - paid);
                paid = next;
            }
        }

        /**
         * Restore the published source without supplying omitted weights.
         * @param attributes exact authored table
         * @return checked source at the advertised probability denominator
         */
        private static Source read(AttributeMap attributes) {
            String id = attributes.require("id", String.class);
            String path = "loot.sources." + id;
            fields(attributes, Set.of("id", "empty", "grades", "choices"), path);
            var weights = attributes.require("grades", AttributeMap.class);
            var grades = new EnumMap<Quality, Integer>(Quality.class);
            for (String grade : weights.values().keySet()) {
                grades.put(Quality.valueOf(grade), number(weights, grade, path + ".grades"));
            }
            return new Source(id, number(attributes, "empty", path), grades,
                    attributes.requireList("choices", AttributeMap.class).stream().map(Choice::read).toList());
        }

        /** @return original quality weights and choices in their stable authored selection order */
        private AttributeMap attributes() {
            var weights = new LinkedHashMap<String, Object>();
            for (Quality grade : Quality.values()) {
                weights.put(grade.name(), grades.get(grade));
            }
            return new AttributeMap(Map.of("id", id, "empty", empty, "grades", new AttributeMap(weights),
                    "choices", choices.stream().map(Choice::attributes).toList()));
        }
    }

    /**
     * A checked relative alternative for a single already selected grade.
     * @param grade authored production grade
     * @param template reusable item definition address
     * @param professions allowed permanent professions, empty for every profession
     * @param weight relative chance within compatible variants of the selected grade
     */
    public record Choice(Quality grade, String template, Set<Profession> professions, int weight) {
        /**
         * Freeze the authored class set and require a finite positive relative weight.
         * @throws IllegalArgumentException if the reference or weight is invalid
         */
        public Choice {
            java.util.Objects.requireNonNull(grade, "loot choice grade");
            ItemTemplate.requireId(template);
            professions = Set.copyOf(professions);
            if (weight < 1 || weight > MARKS) {
                throw new IllegalArgumentException("Invalid loot choice weight");
            }
        }

        /**
         * Confirm that the actual authored item carries the original selected production grade.
         * @param item resolved authorized item definition
         * @return the checked definition to use for this source
         * @throws IllegalArgumentException if it cannot produce a piece of this variant's exact quality
         */
        public ItemTemplate verify(ItemTemplate item) {
            if (!template.equals(item.id()) || item.initialRating() == null || item.initialRating().quality() != grade) {
                throw new IllegalArgumentException("Invalid loot variant " + template + " for grade " + grade);
            }
            return item;
        }

        /**
         * Check permanent class and exactly the one selected grade without drawing again.
         * @param profession recipient's confirmed class
         * @param selected original quality result
         * @return whether this variant belongs in the second draw
         */
        private boolean matches(Profession profession, Quality selected) {
            return grade == selected && (professions.isEmpty() || professions.contains(profession));
        }

        /**
         * Restore one exact grade, item reference and authorized class subset.
         * @param attributes saved variant
         * @return checked variant
         */
        private static Choice read(AttributeMap attributes) {
            fields(attributes, Set.of("grade", "template", "professions", "weight"), "loot.choice");
            return new Choice(Quality.valueOf(attributes.require("grade", String.class)), attributes.require("template", String.class),
                    Set.copyOf(attributes.requireList("professions", String.class).stream().map(Profession::valueOf).toList()),
                    number(attributes, "weight", "loot.choice"));
        }

        /** @return the exact reusable variant as authored attributes */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("grade", grade.name(), "template", template, "weight", weight,
                    "professions", professions.stream().sorted().map(Profession::name).toList()));
        }
    }
}
