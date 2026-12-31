package de.jadventure.business.world.player;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.model.world.Attributes;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * A single equipped container and its own distinct pieces in the confirmed inventory.
 *
 * <p>A bag binds the equipped container piece to its exact slot. Its contents retain separate IDs.
 * The bag's {@link #grams()} calculation includes the container and the effective carried mass of its
 * contents. Use {@link Possessions} for changes to equipment and for moving pieces between a bag
 * and regular inventory.</p>
 */
@Getter
@Accessors(fluent = true)
public final class EquippedBag extends GameObject {
    /** Exact piece in the bag slot. */
    @ManualAttributes("bag")
    private final ItemPiece bag;
    /** Pieces contained while this bag is equipped. */
    @ManualAttributes("contents")
    private final List<ItemPiece> contents;

    /**
     * Construct one valid bag and its immutable contents.
     * @param slot equipped container position
     * @param bag actual piece in the position
     * @param contents compatible contained pieces
     * @throws IllegalArgumentException if the bag or one of its contents is invalid
     */
    public EquippedBag(Slot slot, ItemPiece bag, List<ItemPiece> contents) {
        super(slot.name());
        this.bag = bag;
        this.contents = List.copyOf(contents);
        if (!bag.kind().container() || contents.size() > CarryingRules.BAG_ENTRIES
                || contents.stream().anyMatch(piece -> !accepts(bag.kind(), piece.kind()))) {
            throw new IllegalArgumentException("Invalid equipped container or contents");
        }
    }

    /**
     * Restore the owning bag slot and its captured pieces.
     * @param attributes saved equipped slot and all its pieces
     */
    @RestoreConstructor
    EquippedBag(Attributes attributes) {
        this(Slot.valueOf(attributes.require("name", String.class)), attributes.object("bag", ItemPiece.class),
                attributes.objects("contents", ItemPiece.class));
    }

    /** @return the exact position of the container */
    public Slot slot() {
        return Slot.valueOf(name());
    }

    /** @return total bag and content mass while equipped */
    public BigInteger grams() {
        return CarryingRules.mass(bag, false).add(contents.stream()
                .map(item -> CarryingRules.mass(item, bag.kind() == Kind.PACK)).reduce(BigInteger.ZERO, BigInteger::add));
    }

    /**
     * Check the separately registered category policy before storing an item in a bag.
     * @param container kind of the equipped bag
     * @param item category of the candidate content
     * @return whether the category fits without permitting nested containers
     */
    private static boolean accepts(Kind container, Kind item) {
        return !item.container() && (container != Kind.QUIVER || item == Kind.AMMUNITION);
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("bag", bag.attributes());
        attributes.put("contents", contents.stream().map(ItemPiece::attributes).toList());
    }

    /** Four equipped container slots separate from hand positions. */
    public enum Slot {
        /** First bag slot. */
        BAG_1,
        /** Second bag slot. */
        BAG_2,
        /** Third bag slot. */
        BAG_3,
        /** Fourth bag slot. */
        BAG_4
    }
}
