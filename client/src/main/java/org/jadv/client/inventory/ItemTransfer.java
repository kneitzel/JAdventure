package org.jadv.client.inventory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jadv.client.inventory.OwnedItems.Piece;
import org.jadv.client.session.Commands;
import org.jadv.protocol.message.ItemOrder;

/** One selection of a destination and quantity. The server verifies the final stock. */
final class ItemTransfer {
    /** Supported transactions and their visible confirmation labels. */
    @lombok.RequiredArgsConstructor
    enum Action {
        /** Create a second stack. */
        SPLIT("Teilen"),
        /** Move units into an existing stack. */
        MERGE("Bündeln"),
        /** Relocate a whole piece. */
        MOVE("Bewegen");

        /** Button caption. */
        final String label;
    }

    /** Operation sent after explicit selection. */
    final Action action;
    /** Source piece from the displayed revision. */
    final Piece source;
    /** Maximum selectable quantity. */
    final int limit;
    /** Available destinations, including an empty ID for ordinary inventory. */
    private final List<Target> targets = new ArrayList<>();
    /** Selected destination. */
    private int index;
    /** Selected number of units. */
    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private int units = 1;

    /** A possible destination, including special containers with restricted contents.
     * @param id item or container identifier, empty for an ordinary slot
     * @param label readable position and identity
     * @param refusal known problem, empty if the server may check the proposal
     */
    private record Target(String id, String label, String refusal) {}

    /** Offer the destinations that match the selected operation.
     * @param owned current private revision
     * @param source selected item
     * @param action move, split or merge
     * @param number personal number lookup
     */
    ItemTransfer(OwnedItems owned, Piece source, Action action, Function<String, String> number) {
        this.source = source;
        this.action = action;
        limit = switch (action) {
            case SPLIT -> source.units() - 1;
            case MERGE -> Math.min(199, source.units());
            case MOVE -> 1;
        };
        switch (action) {
            case SPLIT -> targets.add(new Target("", "Neuer Stapel", ""));
            case MERGE -> {
                for (var piece : owned.matches(source)) {
                    targets.add(new Target(piece.id(), number.apply(piece.id()) + " · " + piece.units() + "× "
                            + piece.place(), piece.protectedItem() ? "Ziel geschützt" : ""));
                }
            }
            case MOVE -> {
                if (!source.place().equals("Inventar")) targets.add(new Target("", "Gepäck", ""));
                for (var bag : owned.bags()) {
                    if (source.place().equals(bag.bag())) continue;
                    String refusal = bag.type().equals("quiver") && !source.type().equals("arrow")
                            ? "Köcher nur für Pfeile" : owned.contents(bag.bag()).size() >= 8 ? "Tasche voll" : "";
                    targets.add(new Target(bag.id(), bag.bag() + " · " + bag.name(), refusal));
                }
            }
        }
    }

    /** Explain an action with no possible destination.
     * @return refusal or empty when selection is possible
     */
    String unavailable() {
        if (source.place().isEmpty()) return "Erst Details mit Neu laden.";
        if (source.place().equals("Lager")) return "Erst aus dem Lager holen.";
        if (source.place().equals("Angelegt")) return "Erst ablegen.";
        if (action != Action.MOVE && source.protectedItem()) return "Stapel geschützt.";
        if (action == Action.MOVE) {
            if (source.container()) return "Taschen lassen sich nicht ineinander legen.";
            if (targets.isEmpty()) return "Erst eine Tasche anlegen.";
        } else if (limit < 1 || !source.stack()) return "Kein teilbarer Stapel.";
        else if (targets.isEmpty()) return "Kein weiterer passender Stapel.";
        return "";
    }

    /** Select a destination by identifier on a pointer drop.
     * @param id destination or empty for ordinary inventory
     * @return whether the destination was offered
     */
    boolean select(String id) {
        for (int i = 0; i < targets.size(); i++) {
            if (targets.get(i).id().equals(id)) {
                index = i;
                return true;
            }
        }
        return false;
    }

    /** Cycle through matching targets.
     * @param delta signed change
     */
    void cycle(int delta) { index = Math.floorMod(index + delta, targets.size()); }

    /** Constrain the requested amount to the source quantity.
     * @param delta signed change
     */
    void change(int delta) { units = Math.clamp(units + delta, 1, limit); }

    /** Show a destination even where its type makes the proposal impossible.
     * @return current destination text
     */
    String label() { return targets.get(index).label(); }

    /** Check the known container constraints before dispatch.
     * @return current refusal, empty for a possible destination
     */
    String refusal() { return targets.get(index).refusal(); }

    /** Submit only the chosen instance, keeping all whole-piece moves at one unit.
     * @param version displayed inventory revision
     * @param manage channel for conditional owner operations
     * @param message visible failure feedback
     */
    void submit(long version, Consumer<ItemOrder> manage, Consumer<String> message) {
        if (!refusal().isEmpty()) message.accept(refusal());
        else manage.accept(new ItemOrder(Commands.action(action.name().toLowerCase(java.util.Locale.ROOT), source.id()), version, "NONE", targets.get(index).id(), units));
    }
}
