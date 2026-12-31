package de.jadventure.business.world.area;

import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.model.world.Attributes;

/**
 * Shared public area for a map.
 *
 * <p>The public load uses the map key as its stable lookup identity. Players admitted to the same zone
 * share its current gates, occupants and ground pieces. Runtime state and persistence follow
 * {@link Area}; use {@link Instance} for an independently addressed load of a map.</p>
 */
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
