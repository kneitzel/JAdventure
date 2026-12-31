package de.jadventure.business.world.craft;

import de.jadventure.business.world.area.AreaId;

/**
 * Describe the contact, tool and training terms shared by offline work definitions.
 *
 * <p>{@link CraftRecipe} owns the material exchange at a station.
 * {@link GatheringSite} owns the authored limits of a finite source.
 * The current definition is restored and checked at both stages of work.</p>
 */
public sealed interface WorkDefinition permits CraftRecipe, GatheringSite {
    /** @return exact authoring key of the station recipe or gathering site */
    String name();

    /** @return version shown before confirming the work */
    long revision();

    /** @return exact public zone providing the contact */
    AreaId area();

    /** @return named entry on the current map that must be reachable */
    String entry();

    /** @return reusable template of the exact selected tool */
    String tool();

    /** @return independent track advanced by this work */
    String craft();

    /** @return minimum confirmed tenths required to begin and complete the work */
    int minimumExperience();

    /** @return highest confirmed tenths offered by this source of training */
    int trainingLimit();
}
