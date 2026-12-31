package de.jadventure.client;

import de.jadventure.client.view.PersonalViewState;
import de.jadventure.client.view.PersonalViewState.Scene;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Maintain the actor choices and selection for one overlap in the personal view.
 *
 * <p>Open from the actors hit by the local pointer, then refresh choices against the
 * current scene. Carry the granted reference when issuing an interaction. Visual
 * overlap and anonymous observations are sufficient for display, while only a
 * currently authorized interaction reference can be acted on.
 * Use {@link #authorized(Scene, long)} when rechecking any selected reference against
 * the scene. Changing or withdrawing the scene can remove an otherwise unchanged
 * on-screen choice.</p>
 */
final class DesktopTargetChoice {
    /** Captured references and stable row numbers, filtered again against each frame. */
    private final Map<Long, Integer> ordinals = new HashMap<>();
    /** East cell of the original pointer hit. */
    private int east;
    /** North cell of the original pointer hit. */
    private int north;
    /** Whether selecting an actor should show an explicit action choice. */
    private boolean secondary;
    /** Current keyboard choice, stored as an identity to avoid selecting a different row after withdrawal. */
    private long highlighted;
    /** Explicitly chosen secondary target, still subject to release and cell checks. */
    private long action;
    /** Most recent result of checking those identities against a confirmed frame. */
    private View view = View.EMPTY;

    /**
     * Open a choice at the pointer position without starting a game action.
     * @param hit authorized actors at the position
     * @param secondary whether the operator requested an action menu
     * @param scene current personal frame
     */
    void open(List<VisibleActor> hit, boolean secondary, Scene scene) {
        close();
        if (hit.size() > 1) {
            east = cell(hit.getFirst().getX());
            north = cell(hit.getFirst().getY());
            this.secondary = secondary;
            var identified = hit.stream().filter(PersonalViewState::selectable)
                    .sorted(Comparator.comparingLong(VisibleActor::getReference)).toList();
            for (int i = 0; i < identified.size(); i++) {
                ordinals.put(identified.get(i).getReference(), i + 1);
            }
            refresh(scene);
        }
    }

    /**
     * Show the name and the released NPC designation.
     * @param actor currently identified actor
     * @return visible actor label
     */
    private static String name(VisibleActor actor) {
        return actor.getName() + ("npc".equals(actor.getForm()) ? " · NPC" : "");
    }

    /**
     * Remove vanished references and reject actors that left the original overlap.
     * @param scene current personal frame or null without an authorized release
     */
    void refresh(Scene scene) {
        if (scene == null || ordinals.isEmpty()) {
            close();
            return;
        }
        var choices = scene.actors().values().stream()
                .filter(actor -> PersonalViewState.selectable(actor) && ordinals.containsKey(actor.getReference())
                        && cell(actor.getX()) == east && cell(actor.getY()) == north)
                .sorted(Comparator.comparingLong(VisibleActor::getReference)).toList();
        if (action > 0) {
            var current = choices.stream().filter(actor -> actor.getReference() == action).findFirst().orElse(null);
            if (current == null) {
                close();
            } else {
                view = new View(List.of(), 0, current, Map.copyOf(ordinals));
            }
        } else if (choices.isEmpty()) {
            close();
        } else {
            var remaining = choices.stream().map(VisibleActor::getReference).collect(Collectors.toSet());
            ordinals.keySet().retainAll(remaining);
            if (!ordinals.containsKey(highlighted)) {
                highlighted = choices.getFirst().getReference();
            }
            view = new View(choices, highlighted, null, Map.copyOf(ordinals));
        }
    }

    /**
     * Move the cursor within the currently released choices.
     * @param step signed number of rows
     */
    void move(int step) {
        if (!view.choices().isEmpty()) {
            var references = view.choices().stream().map(VisibleActor::getReference).toList();
            highlighted = references.get(Math.floorMod(references.indexOf(highlighted) + step, references.size()));
            view = new View(view.choices(), highlighted, null, view.ordinals());
        }
    }

    /**
     * Resolve a selected reference again before accepting the choice or opening its explicit action.
     * @param reference exact identifying reference from the row
     * @param scene latest confirmed scene
     * @return true when the intended actor is still an authorized member of the overlap
     */
    boolean choose(long reference, Scene scene) {
        refresh(scene);
        if (view.choices().stream().noneMatch(actor -> actor.getReference() == reference)) {
            return false;
        }
        if (secondary) {
            action = reference;
            ordinals.keySet().removeIf(candidate -> candidate != reference);
            refresh(scene);
        } else {
            close();
        }
        return true;
    }

    /** Discard all pending choice and action references. */
    void close() {
        ordinals.clear();
        highlighted = 0;
        action = 0;
        view = View.EMPTY;
    }

    /** {@return an immutable, renderable result of the latest release check} */
    View view() {
        return view;
    }

    /**
     * Resolve an exact current selection by identifying reference, independently of the appearance key.
     * @param scene current personal scene or null after withdrawal
     * @param reference originally selected actor reference
     * @return exact released selectable actor or null
     */
    static VisibleActor authorized(Scene scene, long reference) {
        if (scene == null || reference <= 0) {
            return null;
        }
        return scene.actors().values().stream()
                .filter(actor -> PersonalViewState.selectable(actor) && actor.getReference() == reference)
                .findFirst().orElse(null);
    }

    /**
     * Locate the cell of a confirmed coordinate.
     * @param coordinate east or north position in metres
     * @return containing grid coordinate
     */
    private static int cell(double coordinate) {
        return (int) Math.floor(coordinate);
    }

    /**
     * Current choice or authorized action shown to the player.
     * @param choices current selectable actors in stable order
     * @param highlighted exact reference of the keyboard selection
     * @param action actor for a secondary action, null during choice
     * @param ordinals stable row numbers keyed by exact target reference
     */
    record View(List<VisibleActor> choices, long highlighted, VisibleActor action, Map<Long, Integer> ordinals) {
        /** Renderable state when the overlay is closed. */
        private static final View EMPTY = new View(List.of(), 0, null, Map.of());

        /** {@return whether the choice or its action captures input} */
        boolean open() {
            return !choices.isEmpty() || action != null;
        }

        /**
         * Label a row or its action without renumbering after a sibling leaves.
         * @param actor exact visible candidate
         * @return current label prefixed with its original number, visible even for truncated names
         */
        String label(VisibleActor actor) {
            return ordinals.get(actor.getReference()) + " · " + name(actor);
        }
    }
}
