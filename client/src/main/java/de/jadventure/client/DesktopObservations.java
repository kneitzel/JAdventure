package de.jadventure.client;

import de.jadventure.client.view.PersonalViewState.Scene;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Format character and surroundings text from one authorized personal projection.
 *
 * <p>The caller supplies the observed actor or released scene plus any separately
 * confirmed vocation. Descriptions use only the fields the server has released.
 * Use the scene's interaction selection for actions rather than treating displayed
 * labels as object references.</p>
 */
final class DesktopObservations {
    /** Maximum lines offered by the surroundings tool. */
    private static final int SURROUNDINGS_LIMIT = 12;

    /** Prevent instantiation. */
    private DesktopObservations() { }

    /**
     * Describe the confirmed own character.
     * @param actor currently confirmed actor, or null without an authorized frame
     * @param vocation latest confirmed roster class of this exact character
     * @return own description without any data from a selected foreign actor
     */
    static List<String> character(VisibleActor actor, String vocation) {
        if (actor == null || !actor.getOwn()) {
            return List.of();
        }
        var rows = new ArrayList<String>();
        rows.add(actor.getName());
        if (!vocation.isBlank()) {
            rows.add("Klasse: " + vocation);
        }
        rows.add(String.format(Locale.GERMAN, "Position: %.1f / %.1f", actor.getX(), actor.getY()));
        if (actor.hasInspection() && actor.getInspection().hasLifePercent()) {
            rows.add("Leben: " + actor.getInspection().getLifePercent() + " %");
        }
        return List.copyOf(rows);
    }

    /**
     * Describe current observations using only details released for the personal frame.
     * @param scene confirmed frame, or null after withdrawal
     * @return bounded description of visible figures and ground objects
     */
    static List<String> surroundings(Scene scene) {
        if (scene == null) {
            return List.of();
        }
        var rows = new ArrayList<String>();
        scene.actors().values().stream().filter(actor -> !actor.getOwn())
                .map(actor -> actor.getReference() > 0 && !actor.getName().isBlank() ? actor.getName() : "Umriss")
                .forEach(rows::add);
        scene.items().values().stream().map(item -> switch (item.getType()) {
            case "", "outline" -> "Unbekanntes Bodenobjekt";
            case "light" -> "Licht";
            default -> item.hasX() && item.hasY() ? item.getType() : "Unbekanntes Bodenobjekt";
        }).forEach(rows::add);
        return rows.stream().sorted().limit(SURROUNDINGS_LIMIT).toList();
    }
}
