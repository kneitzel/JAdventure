package org.jadv.protocol.message;

import java.util.UUID;

/** A management request at the private revision the owner saw.
 * @param intent operation with its original request key and source UUID
 * @param version displayed inventory revision
 * @param consent loss confirmation or NONE
 * @param target worn bag or receiving stack UUID, otherwise empty
 * @param units quantity to split or merge, otherwise one whole entry
 */
public record ItemOrder(Command intent, long version, String consent, String target, int units) {
    /** Select one complete entry without a destination.
     * @param intent operation with its original request key and source UUID
     * @param version displayed inventory revision
     * @param consent loss confirmation or NONE */
    public ItemOrder(Command intent, long version, String consent) {
        this(intent,version,consent,"",1);
    }

    /** Require the same representation used by the durable receipt.
     * @param text supplied piece or request ID
     * @return whether this is a full lower-case UUID
     */
    public static boolean canonical(String text) {
        try {
            return text != null && UUID.fromString(text).toString().equals(text);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** Validate the loss warning separately from server eligibility and actual ownership.
     * @param operation current management verb
     * @param consent supplied consent
     * @return whether the verb permits this confirmation
     */
    public static boolean accepts(String operation, String consent) {
        return switch (operation) {
            case "drop", "destroy" -> "CONFIRMED".equals(consent) || "VALUABLE".equals(consent);
            case "store", "fetch", "lock", "move", "split", "merge" -> "NONE".equals(consent);
            case null, default -> false;
        };
    }

    /** Check the action-specific fields before sending or projecting an order.
     * A split leaves a remainder and a merge needs an existing target. Neither can move all 200 units.
     * @param operation management verb
     * @param consent supplied consent
     * @param target destination UUID or empty string
     * @param units quantity or whole-entry selector
     * @return whether every supplied field has its expected purpose */
    public static boolean accepts(String operation,String consent,String target,int units) {
        if (!accepts(operation,consent) || target==null || units<1) return false;
        return switch (operation) {
            case "move" -> units==1 && (target.isEmpty() || canonical(target));
            case "split" -> target.isEmpty() && units<200;
            case "merge" -> canonical(target) && units<200;
            default -> target.isEmpty() && units==1;
        };
    }
}
