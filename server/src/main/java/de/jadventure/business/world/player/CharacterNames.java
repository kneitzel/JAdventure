package de.jadventure.business.world.player;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Complete names accepted for local account characters.
 *
 * <p>Check {@link #valid(String)} before accepting a new name. Use {@link #key(String)}
 * when looking up an existing character by its canonical account name. Name validation
 * belongs here, while character ownership is checked by the account operation.</p>
 */
public final class CharacterNames {
    /** Canonical grammar before case normalization. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9 _-]{0,23}");

    /** Stateless shared name rules. */
    private CharacterNames() {
    }

    /**
     * Check the grammar used when creating and addressing a character.
     * @param name displayed complete name
     * @return whether the name is valid
     */
    public static boolean valid(String name) {
        return name != null && NAME.matcher(name).matches() && name.equals(name.strip());
    }

    /**
     * Return the exact name key used for duplicate checks and private addressing.
     * @param name complete valid character name
     * @return case-normalized name key
     * @throws IllegalArgumentException if the complete name is malformed
     */
    public static String key(String name) {
        if (!valid(name)) {
            throw new IllegalArgumentException("Invalid character name");
        }
        return name.toLowerCase(Locale.ROOT);
    }
}
