package de.jadventure.business.world.player;

import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.AttributeObject;
import de.jadventure.model.world.Attributes;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;

import java.util.List;
import java.util.Map;

/**
 * A player's ordered inventory.
 *
 * <p>Use this value for the original generic inventory shape shared by player construction and
 * legacy snapshots. {@link Player} adapts identifiable pieces into {@link Possessions} while
 * preserving the order observed by callers of {@link Player#inventory()}.</p>
 *
 * @param elements owned example items in order
 */
public record Inventory(@ManualAttributes("elements") List<GameObject> elements) implements AttributeObject {
    /** Snapshot the ordered items. */
    public Inventory {
        elements = List.copyOf(elements);
    }

    /**
     * Restore the ordered game objects through their saved classes.
     * @param attributes saved inventory attributes
     */
    @RestoreConstructor
    Inventory(Attributes attributes) {
        this(attributes.objects("elements", GameObject.class));
    }

    /** {@inheritDoc} */
    @Override
    public AttributeMap attributes() {
        return AttributeMap.of(Inventory.class, Map.of("elements",
                elements.stream().map(GameObject::attributes).toList()));
    }
}
