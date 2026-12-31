package de.jadventure.model.world;

/**
 * An object that can provide a detached snapshot of its saved fields.
 *
 * <p>{@link #attributes()} records the concrete type and saved values for the object itself.
 * An owner may embed this snapshot or store it at an independent address when the
 * persistence rules supply one. {@link Attributes} supplies the typed readers for
 * restoration.</p>
 */
public interface AttributeObject {
    /**
     * Capture this object's saved state and concrete class name.
     * @return detached attribute snapshot
     */
    AttributeMap attributes();
}
