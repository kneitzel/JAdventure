package org.jadv.protocol;

import java.util.UUID;

/**
 * A named player character without private account data.
 * @param id permanent character key
 * @param name public display name
 * @param race catalogue identifier
 * @param vocation permanent class or empty before selection
 */
public record Hero(UUID id, String name, String race,String vocation) {
    /** @param id verified id
     * @param name display name
     * @param race catalogue entry */
    public Hero(UUID id,String name,String race) { this(id,name,race,""); }
}
