package de.jadventure.business.world.social;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.player.CharacterNames;
import de.jadventure.model.world.Attributes;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * A character's private, durable mute preferences by complete character name.
 *
 * <p>Use {@link #nameKey(String)} to normalize complete character names. An owner can
 * create a replacement preference snapshot with {@link #with(String, boolean)} and check
 * visibility with {@link #contains(String)}. The preference is scoped to the character
 * who saved it and independent of the current visit.</p>
 */
public final class IgnoredCharacters extends GameObject {
    /** Number of individually retained preferences per local character. */
    private static final int CAPACITY = 256;
    /** Normalized muted names owned by this exact character. */
    @ManualAttributes("names")
    private final Set<String> names;

    /**
     * Start with no persisted mutes.
     * @param owner canonical player snapshot key without the type prefix
     */
    public IgnoredCharacters(String owner) {
        this(owner, Set.of());
    }

    /**
     * Read private preferences from the owner's attributed snapshot.
     * @param attributes saved owner and name keys
     * @throws IllegalArgumentException if the saved names do not satisfy the account grammar
     */
    @RestoreConstructor
    IgnoredCharacters(Attributes attributes) {
        this(attributes.require("name", String.class), attributes.map().requireList("names", String.class));
    }

    /**
     * Construct the validated immutable name set.
     * @param owner canonical player key
     * @param supplied stored or staged name keys
     * @throws IllegalArgumentException if a name is invalid or the set exceeds capacity
     */
    private IgnoredCharacters(String owner, Collection<String> supplied) {
        super(owner);
        names = supplied.stream().map(IgnoredCharacters::nameKey).collect(Collectors.toUnmodifiableSet());
        if (names.size() > CAPACITY) {
            throw new IllegalArgumentException("SOCIAL_DENIED");
        }
    }

    /**
     * Use the same complete, case-independent name rule as character creation.
     * @param name displayed name or complete user-entered name
     * @return canonical name key
     * @throws IllegalArgumentException if the supplied name is malformed
     */
    public static String nameKey(String name) {
        if (!CharacterNames.valid(name)) {
            throw new IllegalArgumentException("SOCIAL_DENIED");
        }
        return CharacterNames.key(name);
    }

    /**
     * Test whether this character ignores a different character's complete name.
     * @param name complete other character name
     * @return whether the mute is active
     */
    public boolean contains(String name) {
        return names.contains(nameKey(name));
    }

    /**
     * Stage an ignore or explicit reversal for durable publication.
     * @param name target's complete name
     * @param mute whether to mute or unmute
     * @return candidate saved preference set
     * @throws IllegalArgumentException if the requested name or capacity is invalid
     */
    public IgnoredCharacters with(String name, boolean mute) {
        var next = new TreeSet<>(names);
        String key = nameKey(name);
        boolean changed = mute ? next.add(key) : next.remove(key);
        return changed ? new IgnoredCharacters(name(), next) : this;
    }

    /** @return private sorted name keys for the owner */
    public java.util.List<String> entries() {
        return names.stream().sorted().toList();
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("names", entries());
    }
}
