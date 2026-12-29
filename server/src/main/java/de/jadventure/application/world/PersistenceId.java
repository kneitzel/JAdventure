package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.player.Player;

import java.util.Locale;
import java.util.function.Function;

/** Derives addresses for game objects that can be saved as standalone snapshots. */
enum PersistenceId {
    /** A player is addressed by its lowercased name. */
    PLAYER(Player.class, player -> "player/" + player.name().toLowerCase(Locale.ROOT));

    /** Game object type handled by this rule, including subclasses. */
    private final Class<? extends GameObject> type;

    /** Computes the address after adapting the object to the rule's type. */
    private final Function<GameObject, String> id;

    /**
     * Bind an address function to the class it accepts.
     * @param type game object type handled by the rule
     * @param id function that derives the address
     * @param <T> game object type accepted by the function
     */
    <T extends GameObject> PersistenceId(Class<T> type, Function<T, String> id) {
        this.type = type;
        this.id = object -> id.apply(type.cast(object));
    }

    /**
     * Derive a standalone snapshot address with the first matching rule in declaration order.
     * @param object game object to save
     * @return derived snapshot address
     * @throws IllegalArgumentException if no address rule matches the object
     */
    static String getId(GameObject object) {
        for (PersistenceId rule : values()) {
            if (rule.type.isInstance(object)) {
                return rule.id.apply(object);
            }
        }
        throw new IllegalArgumentException("Object cannot be saved");
    }
}
