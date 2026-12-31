package de.jadventure.business.world.craft;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.item.EquipmentValue.Bonus;
import de.jadventure.business.world.item.EquipmentValue.Quality;
import de.jadventure.business.world.item.EquipmentValue.Requirements;
import de.jadventure.business.world.item.EquipmentValue.Slot;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Approved recipe and its exact station, inputs, original output rating and recycling yields.
 *
 * <p>Store one authored recipe per stable key. The definition specifies which station can execute it,
 * its version and bounded material quantities, and the original rating or recycling results.
 * A reservation in {@link CraftBook.Work} binds the revision of the recipe that was selected.</p>
 */
@Getter
@Accessors(fluent = true)
public final class CraftRecipe extends GameObject implements WorkDefinition {
    /** Authorized release of the recipe currently offered to the player. */
    @ManualAttributes("revision")
    private final long revision;
    /** Profession training track, independent of the player's permanent class. */
    @ManualAttributes("craft")
    private final String craft;
    /** Authored training requirement when recorded in the source snapshot. */
    @ManualAttributes("minimumExperience")
    @Getter(AccessLevel.NONE)
    private final OptionalInt minimumExperience;
    /** Authored training cap when recorded in the source snapshot. */
    @ManualAttributes("trainingLimit")
    @Getter(AccessLevel.NONE)
    private final OptionalInt trainingLimit;
    /** Public area where this profile can be used. */
    @ManualAttributes("area")
    private final AreaId area;
    /** Authored station entry inside that area. */
    @ManualAttributes("entry")
    private final String entry;
    /** Exact reusable template of a tool needed at the station. */
    @ManualAttributes("tool")
    private final String tool;
    /** Exact reusable template of the resulting equipment. */
    @ManualAttributes("output")
    private final String output;
    /** Required material units by template. */
    @ManualAttributes("materials")
    private final Map<String, Integer> materials;
    /** Recycling results by template. */
    @ManualAttributes("salvage")
    private final Map<String, Integer> salvage;
    /** Original output level and quality. */
    @ManualAttributes("level")
    private final int level;
    /** Original equipment slot. */
    @ManualAttributes("slot")
    private final Slot slot;
    /** Original equipment quality. */
    @ManualAttributes("quality")
    private final Quality quality;
    /** Percent allocation over independently rated statistics. */
    @ManualAttributes("weights")
    private final Map<String, Integer> weights;
    /** Original produced additions within the output quality's limit. */
    @ManualAttributes("nativeBonuses")
    private final List<Bonus> nativeBonuses;
    /** Independent requirements for wearing the original output. */
    @ManualAttributes("wearer")
    private final Optional<Requirements> wearer;
    /** Optional published replacement improvement with independent wearer requirements. */
    @ManualAttributes("upgrade")
    private final Optional<Bonus> upgrade;

    /**
     * Restore a confirmed offline recipe with bounded material terms.
     * @param attributes complete authored recipe
     * @throws IllegalArgumentException if any required field or recycling allocation is invalid
     */
    @RestoreConstructor
    CraftRecipe(Attributes attributes) {
        super(attributes);
        revision = attributes.require("revision", BigInteger.class).longValueExact();
        craft = key(attributes.require("craft", String.class));
        minimumExperience = optionalTraining(attributes, "minimumExperience");
        trainingLimit = optionalTraining(attributes, "trainingLimit");
        checkTraining(minimumExperience(), trainingLimit());
        area = new AreaId(attributes.require("area", String.class));
        entry = key(attributes.require("entry", String.class));
        tool = ItemTemplate.requireId(attributes.require("tool", String.class));
        output = ItemTemplate.requireId(attributes.require("output", String.class));
        materials = numbers(attributes.require("materials", AttributeMap.class));
        salvage = numbers(attributes.require("salvage", AttributeMap.class));
        level = attributes.require("level", BigInteger.class).intValueExact();
        slot = Slot.valueOf(attributes.require("slot", String.class));
        quality = Quality.valueOf(attributes.require("quality", String.class));
        weights = numbers(attributes.require("weights", AttributeMap.class));
        nativeBonuses = attributes.map().values().containsKey("nativeBonuses")
                ? attributes.map().requireList("nativeBonuses", AttributeMap.class).stream().map(Bonus::read).toList() : List.of();
        wearer = Optional.ofNullable(attributes.valueOr("wearer", AttributeMap.class, null)).map(Requirements::read);
        upgrade = Optional.ofNullable(attributes.valueOr("upgrade", AttributeMap.class, null)).map(Bonus::read);
        key(name());
        if (revision < 1 || area.zoneMapId().isEmpty() || materials.isEmpty() || salvage.isEmpty()
                || materials.containsKey(output) || materials.containsKey(tool) || output.equals(tool)
                || level < quality.minimum() || level > quality.maximum()
                || weights.values().stream().mapToInt(Integer::intValue).sum() != 100
                || salvage.entrySet().stream().anyMatch(entry -> entry.getValue() >= materials.getOrDefault(entry.getKey(), 0))) {
            throw new IllegalArgumentException("Invalid crafting station or material cycle");
        }
        materials.keySet().forEach(ItemTemplate::requireId);
        salvage.keySet().forEach(ItemTemplate::requireId);
    }

    /** {@inheritDoc} */
    @Override
    public int minimumExperience() {
        return minimumExperience.orElse(0);
    }

    /** {@inheritDoc} */
    @Override
    public int trainingLimit() {
        return trainingLimit.orElse(300);
    }

    /**
     * Keep an authored training field only when present in the original attributes.
     * @param attributes saved workshop recipe
     * @param key exact optional training field
     * @return checked integer value if supplied
     */
    private static OptionalInt optionalTraining(Attributes attributes, String key) {
        return attributes.map().values().containsKey(key)
                ? OptionalInt.of(attributes.require(key, BigInteger.class).intValueExact()) : OptionalInt.empty();
    }

    /** @return exact persistence address of this authored recipe */
    public String address() {
        return "recipe/" + name();
    }

    /**
     * Read exact bounded integer amounts by authored key.
     * @param attributes nested quantities or percentages
     * @return immutable map of positive authored amounts
     * @throws IllegalArgumentException if an amount is out of bounds
     */
    private static Map<String, Integer> numbers(AttributeMap attributes) {
        if (attributes.values().size() > 16) {
            throw new IllegalArgumentException("Too many crafting terms");
        }
        var result = new LinkedHashMap<String, Integer>();
        attributes.values().forEach((key, value) -> {
            if (!(value instanceof BigInteger number) || number.signum() <= 0 || number.compareTo(BigInteger.valueOf(1000)) > 0) {
                throw new IllegalArgumentException("Invalid crafting amount");
            }
            result.put(key, number.intValueExact());
        });
        return Map.copyOf(result);
    }

    /**
     * Validate an identifier already used in the author's maps and world package.
     * @param value canonical key
     * @return checked key
     * @throws IllegalArgumentException if the key is not canonical
     */
    static String key(String value) {
        if (!value.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
            throw new IllegalArgumentException("Invalid crafting key");
        }
        return value;
    }

    /**
     * Validate the common bounds used by recipes and gathering definitions.
     * @param minimum mandatory confirmed tenths
     * @param limit highest tenths teachable by this definition
     * @throws IllegalArgumentException if the bounded training interval is invalid
     */
    static void checkTraining(int minimum, int limit) {
        if (minimum < 0 || limit < Math.max(1, minimum) || limit > 1_000) {
            throw new IllegalArgumentException("Invalid crafting training limits");
        }
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("revision", revision);
        attributes.put("craft", craft);
        minimumExperience.ifPresent(value -> attributes.put("minimumExperience", value));
        trainingLimit.ifPresent(value -> attributes.put("trainingLimit", value));
        attributes.put("area", area.value());
        attributes.put("entry", entry);
        attributes.put("tool", tool);
        attributes.put("output", output);
        attributes.put("materials", new AttributeMap(new LinkedHashMap<>(materials)));
        attributes.put("salvage", new AttributeMap(new LinkedHashMap<>(salvage)));
        attributes.put("level", level);
        attributes.put("slot", slot.name());
        attributes.put("quality", quality.name());
        attributes.put("weights", new AttributeMap(new LinkedHashMap<>(weights)));
        if (!nativeBonuses.isEmpty()) {
            attributes.put("nativeBonuses", nativeBonuses.stream().map(Bonus::attributes).toList());
        }
        wearer.ifPresent(requirements -> attributes.put("wearer", requirements.attributes()));
        upgrade.ifPresent(bonus -> attributes.put("upgrade", bonus.attributes()));
    }
}
