package org.jadv.client.career;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.UUID;
import org.jadv.client.session.OutfitSelection;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.model.Hero;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Exercise the trainer tab at the smallest supported body size. */
@Tag("JADV-78")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class OutfitsTest {
    /** One admitted mage. */
    private final Hero hero = new Hero(UUID.randomUUID(), "Fink", "human", "mage");
    /** Character body with reserved resize grip. */
    private final Tools.Box body = new Tools.Box(0, 0, 196, 78);
    /** Choices sent through either input path. */
    private final ArrayList<OutfitSelection> sent = new ArrayList<>();
    /** One set list, including a manual refresh control. */
    private final Outfits outfits = new Outfits(hero, sent::add, sent::clear);

    /** Paint the current body before using a control. */
    private void draw() {
        var g = new BufferedImage(196, 78, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            assertTrue(outfits.draw(g, body));
        } finally {
            g.dispose();
        }
    }

    /** Reject a hidden path, a stale button and a keyboard action after withdrawal. */
    @Test void paths() {
        assertTrue(outfits.key(SDLK_O));
        var release = Wizard.data("sets", "Frostmagier\nVerteidiger\nArkanist", "saved", "Arkanist");
        assertTrue(outfits.update(10, release));
        draw();
        outfits.click(body, 35, 60);
        assertEquals(new OutfitSelection("Arkanist", 10, true), sent.getFirst());
        assertTrue(outfits.key(SDLK_RIGHT));
        draw();
        assertTrue(outfits.update(11, release));
        outfits.click(body, 138, 60);
        assertEquals(1, sent.size());
        draw();
        outfits.key(SDLK_RETURN);
        assertEquals(new OutfitSelection("Frostmagier", 11, false), sent.getLast());
        draw();
        outfits.update(11, null);
        outfits.key(SDLK_S);
        draw();
        outfits.click(body, 138, 60);
        assertEquals(2, sent.size());
        assertTrue(outfits.key(SDLK_ESCAPE));
        assertFalse(outfits.key(SDLK_S));
    }
}
