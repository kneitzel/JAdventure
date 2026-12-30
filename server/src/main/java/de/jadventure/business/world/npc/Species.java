package de.jadventure.business.world.npc;

import de.jadventure.model.world.Attributes;

import java.util.Locale;
import java.util.Optional;

/**
 * Appearance independent of behavior, damage and creature identity.
 *
 * <p>Use {@link #key()} to expose the stable appearance selection to the presentation layer.
 * The species does not choose an NPC's behavior or change its identity. Those decisions remain in
 * the template's behavior reference and the actor's own state.</p>
 */
public enum Species {
    /** Field hare. */ HARE,
    /** Mill rat. */ RAT,
    /** Ordinary wolf. */ WOLF,
    /** Alpha wolf. */ ALPHA,
    /** Young dragon. */ DRAGON;

    /** @return stable lower-case authored and wire key */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Read an explicit species while preserving the original template and snapshot shape.
     * @param attributes saved object
     * @return authored species when present
     */
    static Optional<Species> read(Attributes attributes) {
        return Optional.ofNullable(attributes.valueOr("species", String.class, ""))
                .filter(key -> !key.isBlank()).map(key -> valueOf(key.toUpperCase(Locale.ROOT)));
    }
}
