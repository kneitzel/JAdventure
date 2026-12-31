package de.jadventure.business.world.item;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * One identifiable piece, with attributes independent of the place where it is held.
 *
 * <p>The UUID identifies the same physical piece across ownership and placement changes. A piece stores
 * the relevant template values at creation and restores without reloading the authored template. New
 * pieces can use generated UUIDs or the identity already reserved for a refill.</p>
 *
 * <p>Use {@link #stacksWith(ItemPiece)} before combining stack portions. {@link #withQuantity(UUID,
 * BigInteger)} can preserve the original identity or create the separated portion under a fresh
 * identity. A bound starter piece, worn tool or separately rated piece retains its own
 * non-fungible attributes.</p>
 */
@Getter
@Accessors(fluent = true)
public final class ItemPiece extends GameObject {
    /** Piece identity, retained when the owning location changes. */
    @ManualAttributes("pieceId")
    private final UUID pieceId;
    /** Address of the template used to create the piece. */
    @ManualAttributes("template")
    private final String templateId;
    /** Category captured at creation. */
    @ManualAttributes("kind")
    private final ItemTemplate.Kind kind;
    /** Mass of each unit in grams, captured when the piece is created. */
    @ManualAttributes("unitGrams")
    private final int unitGrams;
    /** Permanent bound starter provenance on a class-issued equipment piece, or null. */
    @ManualAttributes("starter")
    private final StarterBinding starter;
    /** Captured original rating and optional additions, or null for a conventional piece. */
    @ManualAttributes("equipmentValue")
    private final EquipmentValue value;
    /** Workshop tool durability when this piece has measured uses. */
    @ManualAttributes("wear")
    private final Wear wear;

    /**
     * Create a distinct piece with the current template values.
     * @param template reusable initial state
     */
    public ItemPiece(ItemTemplate template) {
        this(template, UUID.randomUUID());
    }

    /**
     * Create a piece using the identity reserved by a saved refill.
     * @param template reusable initial state
     * @param pieceId provenance-independent piece identity
     */
    public ItemPiece(ItemTemplate template, UUID pieceId) {
        this(template, pieceId, template.stackSize());
    }

    /**
     * Issue one indivisible original for a personal quest, even if ordinary items of its template stack.
     * @param template reusable approved item values
     * @return exact single unit that cannot merge with ordinary pickups
     */
    public static ItemPiece questOriginal(ItemTemplate template) {
        return new ItemPiece(template, UUID.randomUUID(), "");
    }

    /**
     * Capture a template with the quantity policy selected by its issuing operation.
     * @param template reusable initial state
     * @param pieceId independently reserved identity
     * @param stackSize captured count and maximum, or empty for a single indivisible unit
     */
    private ItemPiece(ItemTemplate template, UUID pieceId, String stackSize) {
        this(template.name(), stackSize, pieceId, template.id(), template.kind(), template.unitGrams(), null, template.initialRating(),
                template.toolUses() == 0 ? null : new Wear(template.toolUses(), template.toolUses()));
    }

    /**
     * Reserve a bound grey level-one piece using the authorized starter definition.
     * @param template reusable approved initial piece
     * @param owner canonical character address
     * @param allocatedPoints confirmed authored starter budget
     * @return the new owned piece with pinned provenance
     */
    public static ItemPiece starter(ItemTemplate template, String owner, int allocatedPoints) {
        return new ItemPiece(template.name(), template.stackSize(), UUID.randomUUID(), template.id(), template.kind(),
                template.unitGrams(), new StarterBinding(owner, "GREY", 1, allocatedPoints), null, null);
    }

    /**
     * Issue one tool with a physical identity and approved maximum uses.
     * @param template reusable tool definition
     * @param uses number of uses at production
     * @return individual durable workshop item
     */
    public static ItemPiece tool(ItemTemplate template, int uses) {
        return new ItemPiece(template.name(), template.stackSize(), UUID.randomUUID(), template.id(), template.kind(),
                template.unitGrams(), null, null, new Wear(uses, uses));
    }

    /**
     * Rebuild a piece or a portion of one with the supplied identity and captured attributes.
     * @param name captured display name
     * @param stackSize captured count and maximum
     * @param pieceId piece identity
     * @param templateId original template address
     * @param kind captured category
     * @param unitGrams captured unit mass in grams
     * @param starter permanent starter provenance, when issued as bound class equipment
     * @param value independently captured rating for an individual piece
     * @param wear measured workshop uses for an individual piece
     */
    private ItemPiece(String name, String stackSize, UUID pieceId, String templateId, ItemTemplate.Kind kind,
                      int unitGrams, StarterBinding starter, EquipmentValue value, Wear wear) {
        super(name, stackSize);
        this.pieceId = Objects.requireNonNull(pieceId, "piece ID");
        this.templateId = templateId;
        this.kind = kind;
        this.unitGrams = unitGrams;
        this.starter = starter;
        this.value = value;
        this.wear = wear;
        validateIndividual();
    }

    /**
     * Restore a piece without having to reload its original template or owner.
     * @param attributes saved piece fields
     * @throws IllegalArgumentException if the piece ID, template address or category is invalid
     */
    @RestoreConstructor
    ItemPiece(Attributes attributes) {
        super(attributes);
        String saved = attributes.require("pieceId", String.class);
        pieceId = UUID.fromString(saved);
        if (!pieceId.toString().equals(saved)) {
            throw new IllegalArgumentException("Non-canonical piece ID: " + saved);
        }
        templateId = ItemTemplate.requireId(attributes.require("template", String.class));
        kind = ItemTemplate.Kind.valueOf(attributes.require("kind", String.class));
        ItemTemplate.requireCompatibleStack(kind, stackSize());
        unitGrams = ItemTemplate.requireMass(attributes.valueOr("unitGrams", BigInteger.class,
                BigInteger.valueOf(kind.defaultGrams())).intValueExact());
        if (attributes.map().values().containsKey("starter")) {
            var origin = attributes.require("starter", de.jadventure.model.world.AttributeMap.class);
            starter = new StarterBinding(origin.require("owner", String.class), origin.require("quality", String.class),
                    origin.require("level", BigInteger.class).intValueExact(),
                    origin.require("allocatedPoints", BigInteger.class).intValueExact());
        } else {
            starter = null;
        }
        value = attributes.map().values().containsKey("equipmentValue")
                ? attributes.object("equipmentValue", EquipmentValue.class) : null;
        if (attributes.map().values().containsKey("wear")) {
            var data = attributes.require("wear", de.jadventure.model.world.AttributeMap.class);
            wear = new Wear(data.require("max", BigInteger.class).intValueExact(),
                    data.require("remaining", BigInteger.class).intValueExact());
        } else {
            wear = null;
        }
        validateIndividual();
    }

    /**
     * Enforce rating provenance and prevent unique attributes from being attached to fungible stacks.
     * @throws IllegalArgumentException if the valuation refers to a different item or is on a stack
     */
    private void validateIndividual() {
        if ((starter != null || value != null || wear != null) && !stackSize().isEmpty()
                || value != null && (!value.name().equals(templateId) || !value.compatible(kind, stackSize()))) {
            throw new IllegalArgumentException("Invalid unique item attributes");
        }
    }

    /**
     * Attach one workshop rating to the same physical piece.
     * @param rating approved valuation or replacement addition for its original template
     * @return staged piece keeping its ID, category and provenance
     */
    public ItemPiece withValue(EquipmentValue rating) {
        return new ItemPiece(name(), stackSize(), pieceId, templateId, kind, unitGrams, starter,
                Objects.requireNonNull(rating), wear);
    }

    /**
     * Wear this exact tool once.
     * @return same physical identity with one use consumed
     * @throws IllegalArgumentException if the piece is not a usable workshop tool
     */
    public ItemPiece wearOne() {
        if (wear == null || wear.remaining() == 0) {
            throw new IllegalArgumentException("Workshop tool is worn out or unavailable");
        }
        return new ItemPiece(name(), stackSize(), pieceId, templateId, kind, unitGrams, starter, value,
                new Wear(wear.max(), wear.remaining() - 1));
    }

    /** @return represented number of units, or one for an individual piece */
    public BigInteger quantity() {
        return stackSize().isEmpty() ? BigInteger.ONE : new BigInteger(stackSize().substring(0, stackSize().indexOf('/')));
    }

    /** @return maximum supported number of units for this item */
    public BigInteger maximum() {
        return stackSize().isEmpty() ? BigInteger.ONE : new BigInteger(stackSize().substring(stackSize().indexOf('/') + 1));
    }

    /**
     * Check compatibility before combining portions of stacks from the same definition.
     * @param other potential destination stack
     * @return whether the captured item attributes can be represented by one stack
     */
    public boolean stacksWith(ItemPiece other) {
        return !stackSize().isEmpty() && !other.stackSize().isEmpty() && templateId.equals(other.templateId)
                && name().equals(other.name()) && kind == other.kind && unitGrams == other.unitGrams
                && maximum().equals(other.maximum());
    }

    /**
     * Change a stack's amount using either its existing identity or the identity of a split portion.
     * @param id identity of the resulting stack
     * @param quantity positive amount up to the captured maximum
     * @return immutable piece with the adjusted amount
     * @throws IllegalArgumentException if this item is individual or the requested amount cannot be held
     */
    public ItemPiece withQuantity(UUID id, BigInteger quantity) {
        if (stackSize().isEmpty() || quantity.signum() <= 0) {
            throw new IllegalArgumentException("A stack needs a positive amount");
        }
        return new ItemPiece(name(), quantity + "/" + maximum(), id, templateId, kind, unitGrams, starter, value, wear);
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("pieceId", pieceId.toString());
        attributes.put("template", templateId);
        attributes.put("kind", kind.name());
        if (unitGrams != kind.defaultGrams()) {
            attributes.put("unitGrams", unitGrams);
        }
        if (starter != null) {
            attributes.put("starter", new de.jadventure.model.world.AttributeMap(Map.of("owner", starter.owner(),
                    "quality", starter.quality(), "level", starter.level(), "allocatedPoints", starter.allocatedPoints())));
        }
        if (value != null) {
            attributes.put("equipmentValue", value.attributes());
        }
        if (wear != null) {
            attributes.put("wear", new de.jadventure.model.world.AttributeMap(
                    Map.of("max", wear.max(), "remaining", wear.remaining())));
        }
    }

    /**
     * Maximum and remaining uses of one exact workshop tool.
     * @param max approved maximum uses
     * @param remaining durable available uses
     */
    public record Wear(int max, int remaining) {
        /**
         * Ensure the remaining count can be represented by this tool.
         * @throws IllegalArgumentException if the range is invalid
         */
        public Wear {
            if (max < 1 || remaining < 0 || remaining > max) {
                throw new IllegalArgumentException("Invalid tool durability");
            }
        }
    }

    /**
     * Confirmed origin and permanent owner of one bound starter piece.
     * @param owner canonical character address
     * @param quality original approved starter quality
     * @param level original approved item level
     * @param allocatedPoints allocated authored starter budget
     */
    public record StarterBinding(String owner, String quality, int level, int allocatedPoints) {
        /**
         * Check the persisted starter profile.
         * @throws IllegalArgumentException if the owner, grade, level or budget is invalid
         */
        public StarterBinding {
            if (!owner.matches("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?") || !"GREY".equals(quality)
                    || level != 1 || allocatedPoints < 0) {
                throw new IllegalArgumentException("Invalid bound starter profile");
            }
        }
    }
}
