package org.jadv.client.session;

import java.util.UUID;
import org.jadv.protocol.message.Command;

/** Intent construction shared by both game modes. */
public final class Commands {
    /** Static command creation only. */
    private Commands() {}

    /** Creates a non-movement intention.
     * @param op operation
     * @param item optional item ID
     * @return command
     */
    public static Command action(String op,String item) {
        return new Command(op,UUID.randomUUID().toString(),item,0,0);
    }
}
