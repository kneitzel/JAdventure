package org.jadv.client.wizard.model;

import com.google.protobuf.Struct;
import java.util.ArrayList;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.text;

/** An explicit proposal, separate from the observed map and checked again before submission.
 * @param action allowed intervention
 * @param target original inspection row, null when creating a piece
 * @param destination proposed cell in instance coordinates, null when unused
 * @param type selected catalogue key, empty when unused
 */
public record WizardIntervention(Action action, WizardMap.Entity target, Point destination, String type) {
    /** Operations available from the active inspection and the fields each one requires. */
    @lombok.RequiredArgsConstructor
    public enum Action {
        /** Teleport a player still present under the selected arrival proof. */
        TELEPORT("teleport", "Figur teleportieren", true, false),
        /** Relocate the dragon's patrol centre. */
        RELOCATE("relocate", "Drachen versetzen", true, false),
        /** Create an independent piece on the ground. */
        CREATE("createItem", "Stück erzeugen", true, true),
        /** Move an existing piece that remains on the ground. */
        MOVE("moveItem", "Stück versetzen", true, false),
        /** Change an unbound ground piece's type. */
        CHANGE("changeItem", "Typ wechseln", false, true),
        /** Remove an existing piece that remains on the ground. */
        REMOVE("removeItem", "Stück entfernen", false, false),
        /** Refill a still-empty site. */
        REFILL("refill", "Nachschub auslösen", false, false);

        /** Wire action recognised by the authority. */
        @lombok.Getter
        private final String verb;
        /** Visible operation description. */
        @lombok.Getter
        private final String label;
        /** Whether a separately proposed destination is required. */
        @lombok.Getter
        private final boolean location;
        /** Whether a catalogue choice is required. */
        @lombok.Getter
        private final boolean catalogue;

        /** Test whether this action can target the current inspection category.
         * @param target selected record or null for a new piece
         * @return whether to offer this action in the separate window
         */
        public boolean offers(WizardMap.Entity target) {
            if (this == CREATE) return true;
            if (target == null) return false;
            return switch (this) {
                case TELEPORT -> target.kind().equals("player") && !target.arrival().isBlank();
                case RELOCATE -> target.kind().equals("npc") && target.key().equals("dragon");
                case MOVE, CHANGE, REMOVE -> target.kind().equals("item");
                case REFILL -> target.kind().equals("vacant");
                default -> false;
            };
        }
    }

    /** Check category, identity, coordinates and catalog before accepting the proposal.
     * @param map latest privileged map and its current confirmed rows
     * @return whether this proposal may be sent for authoritative validation
     */
    public boolean valid(WizardMap map) {
        if (!action.offers(target)) return false;
        if (action != Action.CREATE && (target.key().isBlank() || map.getEntities().stream().noneMatch(target::matches))) return false;
        if (action.isLocation() && (destination == null || !Double.isFinite(destination.x()) || !Double.isFinite(destination.y())
                || destination.x() < 0 || destination.y() < 0
                || destination.x() >= map.getWidth() || destination.y() >= map.getHeight())) return false;
        return !action.isCatalogue() || Game.ACCOUNT_TYPES.containsKey(type);
    }

    /** Encode only the inputs used by the chosen operation.
     * @return wire request for the original target and proposed arguments
     */
    public Struct body() {
        var fields = new ArrayList<Object>();
        fields.addAll(java.util.List.of("action", action.getVerb()));
        if (action != Action.CREATE) fields.addAll(java.util.List.of("key", target.key()));
        if (action == Action.TELEPORT) fields.addAll(java.util.List.of("arrival", target.arrival()));
        if (action.isLocation()) fields.addAll(java.util.List.of("x", destination.x(), "y", destination.y()));
        if (action.isCatalogue()) fields.addAll(java.util.List.of("type", type));
        return data(fields.toArray());
    }

    /** Match the response to the submitted operation and its technical target.
     * @param response correlated response with an action and affected key
     * @return authoritative key to show in the receipt
     */
    public String confirmed(Struct response) {
        String affected = text(response, "key");
        if (!action.getVerb().equals(text(response, "action"))) throw new IllegalArgumentException("Magierauftrag geändert.");
        if (action == Action.CREATE || action == Action.REFILL) {
            if (!UUID.fromString(affected).toString().equals(affected)) throw new IllegalArgumentException("Ungültiges Stück.");
        } else if (!affected.equals(target.key())) {
            throw new IllegalArgumentException("Magierziel geändert.");
        }
        return affected;
    }
}
