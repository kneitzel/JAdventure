package de.jadventure.business.world.player;

import de.jadventure.business.world.GameObject;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.Map;
import java.util.Objects;

/** A named player game object with a personal inventory. */
@Getter
@Accessors(fluent = true)
public class Player extends GameObject {
    /** Inventory owned by this player. */
    private final Inventory inventory;

    /**
     * Create an individual player with an inventory.
     * @param name display name
     * @param inventory owned inventory
     */
    public Player(String name, Inventory inventory) {
        super(name);
        this.inventory = Objects.requireNonNull(inventory, "inventory");
    }

    /**
     * Restore shared game-object fields and the fields specific to a player.
     * @param attributes saved player attributes
     */
    public Player(Attributes attributes) {
        super(attributes);
        this.inventory = attributes.object("inventory", Inventory.class);
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("inventory", inventory.attributes());
    }
}
