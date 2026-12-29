package org.jadv.client.session;

import com.google.protobuf.Struct;
import java.util.List;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.Vocation;

import static org.jadv.protocol.extension.Wizard.*;

/** A validated projection of one character's development for one preview selection.
 * @param selection exact path and attribute requested
 * @param level current level
 * @param remaining unassigned points
 * @param current active specialisation, empty for the base class
 * @param info confirmed attributes, experience and practice
 * @param preview restrictions and effect of switching
 * @param lesson requirement for the proposed path
 * @param change previewed stat change
 * @param canSpend whether one point may be assigned
 * @param learned whether the proposed path has been earned
 * @param ready whether the proposed path may be activated
 * @param training current authorisation to practise outside combat
 */
public record CareerView(Selection selection, int level, int remaining, String current, String info, String preview,
                  String lesson, String change, boolean canSpend, boolean learned, boolean ready, boolean training) {
    /** Available attributes in the server's allocation order. */
    public static final List<String> ATTRIBUTES = List.of("Kraft", "Geschicklichkeit", "Konstitution",
            "Intelligenz", "Weisheit", "Charisma");

    /** One preview query, independent of the currently activated specialisation.
     * @param path proposed class path or the empty base path
     * @param attribute index in the shared attribute order
     */
    public record Selection(String path, int attribute) {
        /** First preview after starting the tool. */
        public static final Selection BASE = new Selection("", 0);

        /** Describe one preview or confirmation.
         * @param action career or specialise
         * @return request without a player identity
         */
        public Struct request(String action) {
            return data("action", action, "path", path, "attribute", attribute);
        }

        /** Check the requested values against the character's class.
         * @param vocation recognised permanent class
         * @return whether the selection can be sent
         */
        public boolean valid(Vocation vocation) {
            return (path.isEmpty() || vocation.paths().contains(path)) && attribute >= 0
                    && attribute < ATTRIBUTES.size();
        }
    }

    /** Parse the attribute and path projection as one release.
     * @param body correlated belongings response
     * @param selection original requested preview
     * @param vocation confirmed class catalogue entry
     * @return validated class data and permission flags
     * @throws IllegalArgumentException on an invalid reply
     */
    public static CareerView read(Struct body, Selection selection, Vocation vocation) {
        var current = text(body, "current");
        int level = index(body, "level");
        int remaining = index(body, "remaining");
        boolean learned = flag(body, "learned");
        boolean ready = flag(body, "ready");
        boolean canSpend = flag(body, "canSpend");
        boolean training = body.containsFields("training") && flag(body, "training");
        if (!vocation.name().equals(text(body, "name")) || !selection.valid(vocation)
                || !current.isEmpty() && !vocation.paths().contains(current)
                || level < 1 || level > 50 || remaining > 100 || canSpend && remaining == 0 || training && level < 10
                || selection.path().isEmpty() && learned || !selection.path().isEmpty() && ready && (!learned || level < 10))
            throw new IllegalArgumentException("Unpassende Klassenansicht.");
        return new CareerView(selection, level, remaining, current, text(body, "info"), text(body, "preview"),
                text(body, "lesson"), text(body, "change"), canSpend, learned, ready, training);
    }

    /** Decode numeric flags as exact zero or one.
     * @param body class reply
     * @param key named flag
     * @return exact boolean
     * @throws IllegalArgumentException on an invalid value
     */
    private static boolean flag(Struct body, String key) {
        int value = index(body, key);
        if (value > 1) throw new IllegalArgumentException("Unpassende Klassenfreigabe.");
        return value == 1;
    }

    /** Capture the exact level and balance at confirmation.
     * @return one allocation with both original preconditions
     */
    public Struct allocate() {
        return data("action", "allocate", "path", selection.path(), "attribute", selection.attribute(),
                "remaining", remaining, "atLevel", level);
    }

    /** Validated training choices for a specific attempt. An empty key marks the end.
     * @param message server-authored progress
     * @param key canonical attempt identifier or empty for a terminal reply
     * @param turn expected version of the attempt
     * @param moves choices released by the current lesson
     */
    public record Practice(String message, String key, int turn, List<String> moves) {
        /** Read a single training result and its next moves.
         * @param body correlated reply for the current exercise
         * @return current trial progress
         * @throws IllegalArgumentException for malformed choices
         */
        public static Practice read(Struct body) {
            var message = text(body, "message");
            if (!body.containsFields("key") && !body.containsFields("turn") && !body.containsFields("moves"))
                return new Practice(message, "", 0, List.of());
            var key = text(body, "key");
            int turn = index(body, "turn");
            var moves = rows(body, "moves").stream().map(row -> text(row, "title")).toList();
            if (!ItemOrder.canonical(key) || moves.isEmpty() || moves.size() > 5
                    || moves.stream().anyMatch(move -> move.isBlank() || move.length() > 80)
                    || moves.stream().distinct().count() != moves.size())
                throw new IllegalArgumentException("Unpassende Prüfung.");
            return new Practice(message, key, turn, moves);
        }

        /** Freeze a move with its original attempt and turn.
         * @param path current chosen lesson
         * @param move one of the visible choices
         * @return request for exactly this step
         */
        public Struct exercise(String path, String move) {
            return data("action", "exercise", "path", path, "key", key, "turn", turn, "move", move);
        }
    }

    /** Actions and local selector controls. */
    public enum Action {
        /** Browse published paths. */ PATH,
        /** Browse six attributes. */ ATTRIBUTE,
        /** Commit a previewed class path. */ SWITCH,
        /** Commit one previewed point. */ POINT,
        /** Request a new practice attempt. */ BEGIN,
        /** Perform exactly one training step. */ MOVE,
        /** Move up one displayed line. */ UP,
        /** Move down one displayed line. */ DOWN
    }

    /** One immutable action linked to the releases visible at selection.
     * @param action visible command
     * @param view current class preview for network actions
     * @param practice current exercise result for a move
     * @param move exact practice move, otherwise empty
     */
    public record Command(Action action, CareerView view, CareerView.Practice practice, String move) {}
}
