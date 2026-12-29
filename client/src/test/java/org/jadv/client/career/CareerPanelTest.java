package org.jadv.client.career;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jadv.client.session.CareerView;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.model.Vocation;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.protocol.extension.Wizard.data;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Headless paint and input checks for class preview, training and allocation. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class CareerPanelTest {
    /** Actual panel geometry with a nonzero offset. */
    private static final Box BODY = new Box(24, 30, 280, 336);
    /** Test mage for all previews. */
    private static final Vocation MAGE = Vocation.require("mage");
    /** Committed player commands in order. */
    private final List<CareerView.Command> sent = new ArrayList<>();
    /** One independently scoped form. */
    private final CareerPanel panel = new CareerPanel(MAGE, sent::add);

    /** Paint the current release using production geometry. */
    private void draw() {
        var g = new BufferedImage(360, 390, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try { panel.draw(g, BODY); }
        finally { g.dispose(); }
    }

    /** Create a valid server shape for the requested path and balance.
     * @param level current level
     * @param remaining unassigned points
     * @param current active path
     * @param learned whether the proposed path was learned
     * @param ready whether the proposed path can be activated
     * @return validated class data
     */
    private CareerView view(int level, int remaining, String current, boolean learned, boolean ready) {
        var body = data("name", "Magier", "level", level, "remaining", remaining, "current", current,
                "info", "Kraft 12 · Erfahrung 0 / 1500", "preview", "Vorschau", "lesson", "Prüfung",
                "change", " +1 → 13", "canSpend", remaining > 0 ? 1 : 0, "learned", learned ? 1 : 0, "ready", ready ? 1 : 0, "training", level >= 10 ? 1 : 0);
        return CareerView.read(body, panel.choice(), MAGE);
    }

    /** Click the currently painted row.
     * @param row zero-based line index from the top of the panel
     */
    private void click(int row) { panel.click(BODY, BODY.x() + 15, BODY.y() + row * 24 + 12); }

    /** A repaint and a new preview are both required after choosing an attribute or path. */
    @Test @Tag("JADV-103") void preview() {
        draw();
        click(1);
        assertEquals(new CareerView.Selection("Feuermagier", 0), panel.choice());
        click(2);
        assertEquals(0, panel.choice().attribute());
        draw();
        click(2);
        assertEquals(1, panel.choice().attribute());
        var first = view(15, 28, "", true, true);
        panel.update(first, null, false, false, "");
        draw();
        panel.update(null, null, false, false, "");
        click(4);
        assertTrue(sent.isEmpty());
        panel.update(first, null, false, false, "");
        draw();
        click(4);
        click(5);
        assertEquals(List.of(CareerView.Action.SWITCH, CareerView.Action.POINT),
                sent.stream().map(CareerView.Command::action).toList());
        assertEquals(first, sent.getLast().view());
    }

    /** Keyboard traversal reveals an approved move and cannot use it after trainer withdrawal. */
    @Test @Tag("JADV-124") void practice() {
        draw();
        click(1);
        var attempt = new CareerView.Practice("Schritt 0", UUID.randomUUID().toString(), 0, List.of("Feld legen"));
        var first = view(10, 0, "", false, false);
        panel.update(first, attempt, true, false, "");
        draw();
        panel.blur();
        panel.key(SDLK_TAB, SDL_KMOD_SHIFT, false);
        draw();
        panel.key(SDLK_RETURN, 0, true);
        assertTrue(sent.isEmpty());
        panel.key(SDLK_RETURN, 0, false);
        assertEquals(attempt, sent.getFirst().practice());
        assertEquals("Feld legen", sent.getFirst().move());
        panel.update(first, null, false, false, "");
        panel.key(SDLK_RETURN, 0, false);
        assertEquals(1, sent.size());
    }

    /** Locked paths and wrong classes never grant new controls.
     */
    @Test @Tag("JADV-103") void wrongClass() {
        draw();
        click(1);
        assertThrows(IllegalArgumentException.class, () -> view(9, 0, "", true, true));
        panel.update(view(9, 0, "", false, false), null, true, false, "");
        draw();
        click(4);
        click(5);
        assertTrue(sent.isEmpty());
        var wrong = data("name", "Priester", "current", "", "level", 10, "remaining", 0,
                "canSpend", 0, "ready", 0, "learned", 0, "training", 0);
        assertThrows(IllegalArgumentException.class, () -> CareerView.read(wrong, panel.choice(), MAGE));
    }
}
