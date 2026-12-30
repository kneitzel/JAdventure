package de.jadventure.business.world.item;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.career.Career;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable authored budget, fixed roll and independently replaceable workshop additions.
 *
 * <p>Each rating retains its originating template, revision, slot, quality and level so future projections
 * can recover the original allocation. {@link #enhance(Bonus, boolean)} returns a new rating with an
 * updated workshop addition. {@link EquipmentValuation} computes the current wearer's effective values.</p>
 */
@Getter
@Accessors(fluent = true)
public final class EquipmentValue extends GameObject {
    /** Authored revision applied when the piece first came into existence. */
    @StoredAttribute("revision")
    private final long revision;
    /** Original equipment slot used by the valuation profile. */
    @StoredAttribute("slot")
    private final Slot slot;
    /** Quality and its independently bounded production profile. */
    @StoredAttribute("quality")
    private final Quality quality;
    /** Original produced item level. */
    @StoredAttribute("level")
    private final int level;
    /** Exact total originally allocated to the piece. */
    @ManualAttributes("budget")
    private final BigDecimal budget;
    /** Precise original points by fixed or class-relative statistic. */
    @ManualAttributes("points")
    private final Map<String, BigDecimal> points;
    /** Optional workshop addition, independent of production quality. */
    @ManualAttributes("improvement")
    private final Optional<Bonus> improvement;
    /** Independently bounded production enchantments captured with the original quality. */
    @ManualAttributes("nativeBonuses")
    private final List<Bonus> nativeBonuses;
    /** Original base usability requirements when the author supplied them. */
    @ManualAttributes("wearer")
    private final Optional<Requirements> wearer;
    /** Capacity separately paid for when a real stone socket was created. */
    @ManualAttributes("socketCapacity")
    private final Optional<BigDecimal> socketCapacity;
    /** Complete original piece and identity of the installed stone. */
    @ManualAttributes("stone")
    private final Optional<ItemPiece> stone;
    /** Legacy socket effect recorded by previous workshop orders. */
    @ManualAttributes("socket")
    private final Optional<Bonus> socket;

    /**
     * Create an exact rating from an already approved allocation.
     * @param template reusable piece template
     * @param revision approved authoring revision
     * @param slot actual equipment slot
     * @param quality production category
     * @param level original produced item level
     * @param budget total originally allocated
     * @param points original additive points
     */
    public EquipmentValue(String template, long revision, Slot slot, Quality quality, int level, BigDecimal budget,
                          Map<String, BigDecimal> points) {
        this(template, revision, slot, quality, level, budget, points, Optional.empty(), Optional.empty(),
                List.of(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /**
     * Restore the original captured values without consulting a current valuation profile.
     * @param attributes saved values of this individual piece
     * @param revision saved revision value
     * @param slot saved slot value
     * @param quality saved quality value
     * @param level saved level value
     */
    @RestoreConstructor
    EquipmentValue(Attributes attributes, long revision, Slot slot, Quality quality, int level) {
        this(attributes.require("name", String.class), revision, slot, quality, level, number(attributes.map(),
                "budget"), allocation(attributes.require("points", AttributeMap.class)),
                optionalBonus(attributes, "improvement"), optionalBonus(attributes, "socket"),
                attributes.map().values().containsKey("nativeBonuses")
                        ? attributes.map().requireList("nativeBonuses", AttributeMap.class).stream().map(Bonus::read).toList() : List.of(),
                attributes.map().values().containsKey("wearer")
                        ? Optional.of(Requirements.read(attributes.require("wearer", AttributeMap.class))) : Optional.empty(),
                attributes.map().values().containsKey("socketCapacity")
                        ? Optional.of(number(attributes.map(), "socketCapacity")) : Optional.empty(),
                attributes.map().values().containsKey("stone")
                        ? Optional.of(attributes.object("stone", ItemPiece.class)) : Optional.empty());
    }

    /**
     * Capture a base rating and any existing independent additions.
     * @param template original reusable template
     * @param revision original template revision
     * @param slot original equipment slot
     * @param quality original production quality
     * @param level original produced level
     * @param budget confirmed original points
     * @param points original distribution
     * @param improvement optional workshop enhancement
     * @param socket optional legacy independent stone effect
     * @param nativeBonuses bounded original produced enchantments
     * @param wearer optional base requirements independent of additions
     * @param socketCapacity separately approved available gemstone budget
     * @param stone exact original socketed piece
     * @throws IllegalArgumentException if the values are inconsistent
     */
    private EquipmentValue(String template, long revision, Slot slot, Quality quality, int level, BigDecimal budget,
                           Map<String, BigDecimal> points, Optional<Bonus> improvement, Optional<Bonus> socket,
                           List<Bonus> nativeBonuses, Optional<Requirements> wearer, Optional<BigDecimal> socketCapacity,
                           Optional<ItemPiece> stone) {
        super(ItemTemplate.requireId(template));
        this.slot = Objects.requireNonNull(slot);
        this.quality = Objects.requireNonNull(quality);
        var exact = new LinkedHashMap<String, BigDecimal>();
        points.forEach((key, value) -> exact.put(key, value.stripTrailingZeros()));
        this.points = Map.copyOf(exact);
        if (revision < 1 || level < quality.minimum() || level > quality.maximum() || budget.signum() <= 0
                || !this.points.keySet().stream().allMatch(EquipmentValue::statistic)
                || this.points.values().stream().anyMatch(value -> value.signum() < 0)
                || budget.compareTo(this.points.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add)) != 0
                || improvement.filter(bonus -> bonus.points().compareTo(budget) > 0).isPresent()
                || socket.filter(bonus -> bonus.points().compareTo(budget) > 0).isPresent()) {
            throw new IllegalArgumentException("Invalid equipment valuation");
        }
        this.revision = revision;
        this.level = level;
        this.budget = budget.stripTrailingZeros();
        this.improvement = improvement;
        this.socket = socket;
        this.nativeBonuses = List.copyOf(nativeBonuses);
        this.wearer = wearer;
        this.socketCapacity = socketCapacity.map(BigDecimal::stripTrailingZeros);
        this.stone = stone;
        if (nativeBonuses.size() > quality.nativeBonuses()
                || nativeBonuses.stream().map(Bonus::points).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(limit(4)) > 0
                || socketCapacity.filter(value -> value.signum() <= 0 || value.compareTo(limit(5)) > 0).isPresent()
                || socketCapacity.isPresent() && (socket.isPresent() || slot == Slot.GEM)
                || stone.filter(piece -> !validStone(piece)).isPresent()
                || slot == Slot.GEM && (improvement.isPresent() || socket.isPresent() || !nativeBonuses.isEmpty())) {
            throw new IllegalArgumentException("Invalid independent equipment allocation");
        }
    }

    /**
     * Check that the fixed captured rating can fill the actual slot of the exact item category.
     * @param kind original individual item category
     * @param stackSize legacy stack encoding, empty for an individual
     * @return whether the rated slot and original category agree
     */
    boolean compatible(ItemTemplate.Kind kind, String stackSize) {
        return stackSize.isEmpty() && switch (slot) {
            case MAIN_HAND -> kind == ItemTemplate.Kind.SWORD;
            case OFF_HAND -> kind == ItemTemplate.Kind.SHIELD || kind == ItemTemplate.Kind.OFF_HAND_BLADE;
            case TWO_HANDS -> kind == ItemTemplate.Kind.TWO_HANDED;
            case CHEST, LEGS, HEAD, FEET, RING, GEM -> kind == ItemTemplate.Kind.MATERIAL;
        };
    }

    /**
     * Create authored native enchantments and original base requirements with the fixed rating.
     * @param nativeBonuses published enchantments within the production quality and budget
     * @param wearer optional level and primary requirement for using the base piece
     * @return detached original rating with the same base points
     */
    public EquipmentValue produced(List<Bonus> nativeBonuses, Optional<Requirements> wearer) {
        return new EquipmentValue(name(), revision, slot, quality, level, budget, points, improvement, socket,
                nativeBonuses, wearer, socketCapacity, stone);
    }

    /**
     * Install the approved independent workshop addition without reallocating the original piece.
     * @param bonus checked effect and wearer requirements of the proposed addition
     * @return exact rating with its previous workshop addition replaced
     * @throws IllegalArgumentException if the proposed points exceed the independent workshop budget
     */
    public EquipmentValue improve(Bonus bonus) {
        if (bonus.points().compareTo(limit(4)) > 0) {
            throw new IllegalArgumentException("WORK_UPGRADE_BUDGET");
        }
        return enhance(bonus, false);
    }

    /**
     * Open a distinct socket or replace its stone with a complete original piece.
     * @param selected original carried stone, empty when opening an unfilled socket
     * @return detached rating whose socket can travel with the equipment
     */
    public EquipmentValue socket(Optional<ItemPiece> selected) {
        if (selected.isEmpty() && socketCapacity.isPresent()) {
            throw new IllegalArgumentException("WORK_SOCKET_EXISTS");
        }
        return new EquipmentValue(name(), revision, slot, quality, level, budget, points, improvement, Optional.empty(),
                nativeBonuses, wearer, socketCapacity.or(() -> Optional.of(limit(5))), selected);
    }

    /**
     * Check that the exact original gemstone can fit this installed socket.
     * @param candidate complete selected gemstone
     * @return whether the gemstone's independent budget and structure fit
     */
    private boolean validStone(ItemPiece candidate) {
        var rating = candidate.value();
        return rating != null && rating.slot() == Slot.GEM
                && socketCapacity.filter(capacity -> capacity.compareTo(rating.budget()) >= 0).isPresent();
    }

    /**
     * Compute an independent fraction of the captured original budget.
     * @param divisor positive whole allocation divisor
     * @return precise maximum proposed points
     */
    private BigDecimal limit(int divisor) {
        return budget.divide(BigDecimal.valueOf(divisor), java.math.MathContext.DECIMAL128);
    }

    /**
     * Replace the identified addition while preserving the original values and the other addition.
     * @param bonus authorized proposed change
     * @param gem whether this upgrade belongs to the socket
     * @return detached rating for the same item
     */
    public EquipmentValue enhance(Bonus bonus, boolean gem) {
        var addition = Optional.of(bonus);
        return new EquipmentValue(name(), revision, slot, quality, level, budget, points,
                gem ? improvement : addition, gem ? addition : socket, nativeBonuses, wearer, socketCapacity, stone);
    }

    /**
     * Validate the name of a rated attribute or a class-relative bonus.
     * @param key registered attribute key
     * @return whether the key has a known effective interpretation
     */
    static boolean statistic(String key) {
        return "PRIMARY".equals(key) || "SECONDARY".equals(key) || "BLOCK".equals(key)
                || java.util.Arrays.stream(Career.Attribute.values()).anyMatch(attribute -> attribute.name().equals(key));
    }

    /**
     * Read an exact decimal without discarding an integral representation.
     * @param attributes detached owner of the number
     * @param key expected number field
     * @return mathematical value with its stored precision
     * @throws IllegalArgumentException if the field is not an exact supported number
     */
    private static BigDecimal number(AttributeMap attributes, String key) {
        Object value = attributes.values().get(key);
        return value instanceof BigInteger units ? new BigDecimal(units) : attributes.require(key, BigDecimal.class);
    }

    /**
     * Read each original assigned statistic separately.
     * @param attributes confirmed allocation
     * @return exact points by statistic
     */
    private static Map<String, BigDecimal> allocation(AttributeMap attributes) {
        var result = new LinkedHashMap<String, BigDecimal>();
        attributes.values().keySet().forEach(key -> result.put(key, number(attributes, key)));
        return result;
    }

    /**
     * Read an optional installed addition.
     * @param attributes complete saved equipment valuation
     * @param key optional installed bonus name
     * @return saved bonus or an empty slot
     */
    private static Optional<Bonus> optionalBonus(Attributes attributes, String key) {
        return attributes.map().values().containsKey(key)
                ? Optional.of(Bonus.read(attributes.require(key, AttributeMap.class))) : Optional.empty();
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("budget", budget);
        attributes.put("points", new AttributeMap(new LinkedHashMap<>(points)));
        improvement.ifPresent(value -> attributes.put("improvement", value.attributes()));
        socket.ifPresent(value -> attributes.put("socket", value.attributes()));
        if (!nativeBonuses.isEmpty()) {
            attributes.put("nativeBonuses", nativeBonuses.stream().map(Bonus::attributes).toList());
        }
        wearer.ifPresent(requirement -> attributes.put("wearer", requirement.attributes()));
        socketCapacity.ifPresent(capacity -> attributes.put("socketCapacity", capacity));
        stone.ifPresent(piece -> attributes.put("stone", piece.attributes()));
    }

    /** Authored equipment slots and the standard points per level before extensions. */
    @Getter
    @Accessors(fluent = true)
    public enum Slot {
        /** Both hands use twenty points per level. */
        TWO_HANDS(20),
        /** A main weapon uses ten points per level. */
        MAIN_HAND(10),
        /** A shield uses ten points per level. */
        OFF_HAND(10),
        /** A chest piece uses ten points per level. */
        CHEST(10),
        /** Leg armor uses eight points per level. */
        LEGS(8),
        /** A helmet uses seven points per level. */
        HEAD(7),
        /** Boots use five points per level. */
        FEET(5),
        /** Each ring uses four points per level. */
        RING(4),
        /** An individual socket stone uses four points per level. */
        GEM(4);

        /** Standard base points per item level. */
        private final int pointsPerLevel;

        /** @param pointsPerLevel standard base points per produced level */
        Slot(int pointsPerLevel) {
            this.pointsPerLevel = pointsPerLevel;
        }
    }

    /** Production quality, initial level range and allowed native enhancements. */
    @Getter
    @Accessors(fluent = true)
    public enum Quality {
        /** Worn starter grade. */
        GREY(1, 10, 0),
        /** Basic crafted grade. */
        WHITE(1, 40, 0),
        /** Uncommon grade. */
        GREEN(3, 70, 1),
        /** Rare grade. */
        BLUE(5, 100, 2),
        /** High grade. */
        SILVER(10, 150, 3),
        /** Exceptional grade. */
        GOLD(15, 200, 4);

        /** Lowest possible produced item level in the standard profile. */
        private final int minimum;
        /** Highest possible produced item level in the standard profile. */
        private final int maximum;
        /** Number of native enhancements available at production. */
        private final int nativeBonuses;

        /**
         * Assign the published production bounds independently of base points.
         * @param minimum lowest permitted produced level
         * @param maximum highest permitted produced level
         * @param nativeBonuses native bonus count
         */
        Quality(int minimum, int maximum, int nativeBonuses) {
            this.minimum = minimum;
            this.maximum = maximum;
            this.nativeBonuses = nativeBonuses;
        }
    }

    /**
     * Separate improvement or socket with a minimum wearer requirement.
     * @param statistic affected fixed or class-relative statistic
     * @param points persistent rated value
     * @param level minimum wearer level
     * @param primary minimum independently acquired primary attribute
     */
    public record Bonus(String statistic, BigDecimal points, int level, int primary) {
        /**
         * Validate positive finite points and wearer requirements.
         * @throws IllegalArgumentException if a statistic, cost or requirement is invalid
         */
        public Bonus {
            if (!EquipmentValue.statistic(statistic) || points.signum() <= 0 || level < 1 || primary < 0) {
                throw new IllegalArgumentException("Invalid equipment addition");
            }
            points = points.stripTrailingZeros();
        }

        /** @return original persisted bonus and use requirements */
        public AttributeMap attributes() {
            return new AttributeMap(Map.of("statistic", statistic, "points", points, "level", level, "primary", primary));
        }

        /**
         * Restore an independently valued addition.
         * @param attributes saved values
         * @return validated addition
         */
        public static Bonus read(AttributeMap attributes) {
            return new Bonus(attributes.require("statistic", String.class), number(attributes, "points"),
                    attributes.require("level", BigInteger.class).intValueExact(),
                    attributes.require("primary", BigInteger.class).intValueExact());
        }
    }

    /**
     * Independent minimum requirements for the base piece or a fitted gemstone.
     * @param level wearer's confirmed independently earned level
     * @param primary minimum confirmed class-relative attribute
     */
    public record Requirements(int level, int primary) {
        /**
         * Validate requirements before publication or restoration.
         * @throws IllegalArgumentException if a requirement is below its supported minimum
         */
        public Requirements {
            if (level < 1 || primary < 0) {
                throw new IllegalArgumentException("Invalid wearer requirements");
            }
        }

        /** @return original exact saved constraints */
        public AttributeMap attributes() {
            return new AttributeMap(Map.of("level", level, "primary", primary));
        }

        /**
         * Restore explicit requirements from snapshot attributes.
         * @param fields exact authored minimums
         * @return complete checked requirement
         */
        public static Requirements read(AttributeMap fields) {
            return new Requirements(fields.require("level", BigInteger.class).intValueExact(),
                    fields.require("primary", BigInteger.class).intValueExact());
        }
    }

}
