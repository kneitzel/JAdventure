package de.jadventure.model.world;

/** An object that can provide a detached snapshot of its saved fields. */
public interface AttributeObject {
    /**
     * Capture this object's saved state and concrete class name.
     * @return detached attribute snapshot
     */
    AttributeMap attributes();
}
