package de.jadventure.business.world;

import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.AttributeObject;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** A named game object with an optional count and maximum stack size. */
@Getter
@Accessors(fluent = true)
public class GameObject implements AttributeObject {
    /** Required syntax when a stack size is present. */
    private static final Pattern STACK = Pattern.compile("([0-9]+)/([0-9]+)");

    /** Display name of the object. */
    private final String name;

    /** Empty for individual objects, otherwise count and maximum separated by a slash. */
    private final String stackSize;

    /**
     * Create an individual game object.
     * @param name display name
     */
    public GameObject(String name) {
        this(name, "");
    }

    /**
     * Create a game object with its initial stack size.
     * @param name display name
     * @param stackSize empty, or a count and positive maximum separated by a slash
     * @throws IllegalArgumentException if the name or stack size is invalid
     */
    public GameObject(String name, String stackSize) {
        if (name.isBlank()) {
            throw new IllegalArgumentException("Blank game object name");
        }
        checkStackSize(stackSize);
        this.name = name;
        this.stackSize = stackSize;
    }

    /**
     * Restore the fields shared by all game objects.
     * @param attributes saved values with the configured nested-object resolver
     */
    public GameObject(Attributes attributes) {
        this(attributes.require("name", String.class), attributes.valueOr("stackSize", String.class, ""));
    }

    /** {@inheritDoc} */
    @Override
    public final AttributeMap attributes() {
        var attributes = new LinkedHashMap<String, Object>();
        writeAttributes(attributes);
        return AttributeMap.of(getClass(), attributes);
    }

    /**
     * Write the shared fields. Subclasses add their own fields after calling this method.
     * @param attributes destination snapshot fields
     */
    protected void writeAttributes(Map<String, Object> attributes) {
        attributes.put("name", name);
        if (!stackSize.isEmpty()) {
            attributes.put("stackSize", stackSize);
        }
    }

    /**
     * Check the persisted stack format and bounds when a value is present.
     * @param stackSize empty or count and maximum
     */
    private static void checkStackSize(String stackSize) {
        if (stackSize.isEmpty()) {
            return;
        }
        var parts = STACK.matcher(stackSize);
        if (!parts.matches()) {
            throw new IllegalArgumentException("Expected stack size count/maxCount");
        }
        var count = new BigInteger(parts.group(1));
        var maximum = new BigInteger(parts.group(2));
        if (maximum.signum() < 1 || count.compareTo(maximum) > 0) {
            throw new IllegalArgumentException("Stack size is outside its maximum");
        }
    }
}
