package de.jadventure.business.world.area;

import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.model.world.Attributes;

/** Shared public area for a map. */
public final class Zone extends Area {
    /**
     * Start a zone on the selected map.
     * @param map immutable map definition
     */
    public Zone(Map map) {
        super(map);
    }

    /**
     * Restore a saved zone.
     * @param attributes saved zone state
     */
    @RestoreConstructor
    Zone(Attributes attributes) {
        super(attributes);
    }
}
