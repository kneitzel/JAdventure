package de.jadventure.business.world.item;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.Attributes;
import java.math.BigInteger;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Reusable initial attributes for pieces made from one definition.
 *
 * <p>Use {@link #id()} to store a reference by the stable template key. New {@link ItemPiece} objects
 * take a copy of the definition's category, stack and mass values. Each resulting piece can then
 * be moved or changed independently and can restore from its own captured attributes.</p>
 */
@Getter
@Accessors(fluent = true)
public final class ItemTemplate extends GameObject {
    /** Stored address format for item templates. */
    private static final Pattern ID = Pattern.compile("item:[a-z0-9][a-z0-9_-]*");
    /** Stable key independent of the display name. */
    @ManualAttributes("key")
    private final String key;
    /** Initial piece category. */
    @StoredAttribute("kind")
    private final Kind kind;
    /** Mass per individual unit in grams. */
    @ManualAttributes("unitGrams")
    private final int unitGrams;
    /** Positive initial tool uses, or zero when durability is not tracked. */
    @ManualAttributes("toolUses")
    private final int toolUses;
    /** Optional captured starting equipment rating of new ordinary finds or loot. */
    @ManualAttributes("initialRating")
    private final EquipmentValue initialRating;

    /**
     * Define the initial state of new pieces.
     * @param key stable template key
     * @param name displayed item name
     * @param kind item category
     * @param stackSize empty for an individual piece, otherwise count and maximum
     * @throws IllegalArgumentException if the name, key or stack size is incompatible
     */
    public ItemTemplate(String key, String name, Kind kind, String stackSize) {
        this(key, name, kind, stackSize, kind.defaultGrams());
    }

    /**
     * Define new pieces with a specific positive unit mass.
     * @param key stable template key
     * @param name displayed item name
     * @param kind item category
     * @param stackSize empty for an individual piece, otherwise count and maximum
     * @param unitGrams mass of each unit in grams
     * @throws IllegalArgumentException if the key, stack or unit mass is invalid
     */
    public ItemTemplate(String key, String name, Kind kind, String stackSize, int unitGrams) {
        this(key, name, kind, stackSize, unitGrams, 0, null);
    }

    /**
     * Define the original durability of an individual workshop piece.
     * @param key stable template key
     * @param name displayed item name
     * @param kind approved item category
     * @param stackSize legacy count and maximum when fungible
     * @param unitGrams mass of each unit
     * @param toolUses maximum work units or zero for an untracked piece
     * @param initialRating starting captured equipment rules for normal item creation, or null
     * @throws IllegalArgumentException if the tool range or usual item values are invalid
     */
    private ItemTemplate(String key, String name, Kind kind, String stackSize, int unitGrams, int toolUses, EquipmentValue initialRating) {
        super(name, stackSize);
        this.key = Objects.requireNonNull(key, "item key");
        requireId("item:" + key);
        this.kind = Objects.requireNonNull(kind, "item kind");
        requireCompatibleStack(this.kind, stackSize());
        this.unitGrams = requireMass(unitGrams);
        if (toolUses < 0 || toolUses > 10000 || toolUses > 0 && !stackSize().isEmpty()) {
            throw new IllegalArgumentException("Invalid workshop tool template");
        }
        this.toolUses = toolUses;
        if (initialRating != null && (!initialRating.name().equals(id()) || !initialRating.compatible(kind, stackSize())
                || initialRating.socketCapacity().isPresent() || initialRating.socket().isPresent()
                || initialRating.improvement().isPresent())) {
            throw new IllegalArgumentException("Invalid initial equipment rating for item template");
        }
        this.initialRating = initialRating;
    }

    /**
     * Restore initial state with the category's legacy mass when absent.
     * @param attributes saved initial state
     * @param kind decoded item category
     */
    @RestoreConstructor
    ItemTemplate(Attributes attributes, Kind kind) {
        this(attributes.require("key", String.class), attributes.require("name", String.class),
                kind, attributes.valueOr("stackSize", String.class, ""),
                attributes.valueOr("unitGrams", BigInteger.class, BigInteger.valueOf(kind.defaultGrams())).intValueExact(),
                attributes.valueOr("toolUses", BigInteger.class, BigInteger.ZERO).intValueExact(),
                attributes.map().values().containsKey("initialRating") ? attributes.object("initialRating", EquipmentValue.class) : null);
    }

    /**
     * Access this definition's address.
     * @return canonical item template address
     */
    public String id() {
        return "item:" + key;
    }

    /**
     * Validate a link to a stored item template.
     * @param address stored template address
     * @return the validated address
     * @throws IllegalArgumentException if the syntax or type prefix is invalid
     */
    public static String requireId(String address) {
        if (!ID.matcher(address).matches()) {
            throw new IllegalArgumentException("Invalid item template ID: " + address);
        }
        return address;
    }

    /**
     * Enforce restrictions shared by authored templates and saved pieces.
     * @param kind authored category
     * @param stackSize empty for an individual piece
     * @throws IllegalArgumentException if equipment carries a stack size
     */
    static void requireCompatibleStack(Kind kind, String stackSize) {
        if (!kind.stackable() && !stackSize.isEmpty()) {
            throw new IllegalArgumentException("Equipment cannot be stacked");
        }
    }

    /**
     * Validate the unit mass shared by definitions and their pieces.
     * @param unitGrams unit mass in grams
     * @return positive unit mass
     * @throws IllegalArgumentException if the mass is nonpositive
     */
    static int requireMass(int unitGrams) {
        if (unitGrams <= 0) {
            throw new IllegalArgumentException("Item mass must be positive");
        }
        return unitGrams;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("key", key);
        if (unitGrams != kind.defaultGrams()) {
            attributes.put("unitGrams", unitGrams);
        }
        if (toolUses > 0) {
            attributes.put("toolUses", toolUses);
        }
        if (initialRating != null) {
            attributes.put("initialRating", initialRating.attributes());
        }
    }

    /** Item categories represented by the exercise templates. */
    public enum Kind {
        /** Individual shield for the off hand. */
        SHIELD(3_000),
        /** Material piece that can represent a stack. */
        MATERIAL(100),
        /** Individual sword for the main hand. */
        SWORD(1_500),
        /** Light blade assigned to the off hand. */
        OFF_HAND_BLADE(350),
        /** Individual weapon occupying both hands. */
        TWO_HANDED(4_000),
        /** Single standard container for up to eight carried non-container entries. */
        BAG(400),
        /** Single container that carries its contents at one quarter of their mass. */
        PACK(800),
        /** Single specialized container for ammunition. */
        QUIVER(300),
        /** Individual or grouped ammunition suitable for a quiver. */
        AMMUNITION(35);

        /** Legacy unit mass in grams when the snapshot has no explicit mass. */
        @Getter
        @Accessors(fluent = true)
        private final int defaultGrams;

        /** @return whether a piece of this kind can bear a stack size */
        public boolean stackable() {
            return this == MATERIAL || this == AMMUNITION;
        }

        /** @return whether a piece of this kind can fill a container equipment slot */
        public boolean container() {
            return this == BAG || this == PACK || this == QUIVER;
        }

        /** @return whether a piece of this kind can occupy an ordinary hand */
        public boolean held() {
            return this == SHIELD || this == SWORD || this == OFF_HAND_BLADE || this == TWO_HANDED;
        }

        /**
         * Define the default unit mass for a category.
         * @param defaultGrams positive mass in grams
         */
        Kind(int defaultGrams) {
            this.defaultGrams = defaultGrams;
        }
    }
}
