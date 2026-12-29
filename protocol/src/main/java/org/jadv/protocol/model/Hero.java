package org.jadv.protocol.model;

import java.util.UUID;

/**
 * A named player character without private account data.
 * @param id permanent character key
 * @param name public display name
 * @param race catalogue identifier
 * @param vocation permanent class or empty before selection
 * @param form permanent cosmetic body choice
 */
public record Hero(UUID id, String name, String race,String vocation, BodyForm form) {
    /**
     * @param id verified id
     * @param name display name
     * @param race catalogue entry
     * @param vocation permanent class
     */
    public Hero(UUID id, String name, String race, String vocation) {
        this(id, name, race, vocation, BodyForm.defaultFor(race));
    }

    /** @param id verified id
     * @param name display name
     * @param race catalogue entry */
    public Hero(UUID id,String name,String race) { this(id,name,race,""); }
}
