package org.jadv.client.workspace.tools;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.model.ItemGrade;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Financial commands require a matching complete gesture and an active label. */
@Tag("JADV-111")
@Tag("JADV-113")
final class ScrollableToolFormTest {
    /** Minimum expanded layout with a narrow column. */
    private static final Box BODY = new Box(10, 10, 200, 80);

    /** Record local activations without connecting to a server. */
    private static final class TestForm extends ScrollableToolForm {
        /** Exact ordered activation keys. */
        final List<String> sent = new ArrayList<>();

        /** {@inheritDoc} */
        @Override protected void activate(Control control) { sent.add(control.key()); }

        /** Render one current paint to initialise hit regions. */
        void paint() {
            var g = new BufferedImage(300, 180, BufferedImage.TYPE_INT_ARGB).createGraphics();
            try {
                draw(g, BODY);
            } finally {
                g.dispose();
            }
        }
    }

    /** A changed proposal between press and release cancels the gesture and the old keyboard focus. */
    @Test void changedQuote() {
        var form = new TestForm();
        form.show(List.of(ScrollableToolForm.button("Verbindlich buchen", "confirm", "erste")));
        form.paint();
        Box button = form.bounds("confirm", "erste");
        assertNotNull(button);
        int x = button.x() + 10;
        int y = button.y() + 10;
        form.click(BODY, x, y);
        assertTrue(form.sent.isEmpty());
        form.show(List.of(ScrollableToolForm.button("Verbindlich buchen", "confirm", "zweite")));
        form.paint();
        form.release(BODY, x, y);
        assertTrue(form.key(SDLK_RETURN, 0, false));
        assertTrue(form.sent.isEmpty());
        form.click(BODY, x, y);
        form.release(null, x, y);
        assertTrue(form.sent.isEmpty());
        form.click(BODY, x, y);
        form.release(BODY, x, y);
        assertEquals(List.of("zweite"), form.sent);
    }

    /** The six exact grade colors remain visible for focused rows. */
    @Test @Tag("JADV-169") void gradePalette() {
        var form = new TestForm();
        for (var grade : ItemGrade.values()) {
            form.show(List.of(ScrollableToolForm.button(grade.display(), "offer", "item", grade)));
            assertTrue(form.key(SDLK_TAB, 0, false));
            var image = new BufferedImage(300, 180, BufferedImage.TYPE_INT_ARGB);
            var g = image.createGraphics();
            try {
                form.draw(g, BODY);
            } finally {
                g.dispose();
            }
            assertTrue(java.util.Arrays.stream(image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()))
                    .anyMatch(pixel -> pixel == (0xff000000 | grade.rgb())), grade.display());
        }
    }

    /** Narrow layouts can page through every digit before confirming once by keyboard. */
    @Test void keyboard() {
        var form = new TestForm();
        form.show(List.of(ScrollableToolForm.detail("Preis in Kupfer " + Long.MAX_VALUE + " · Quelle · volle Stückkennung"),
                ScrollableToolForm.button("Angezeigte Revision bestätigen", "sign", "aktuell")));
        form.paint();
        assertNull(form.bounds("sign", "aktuell"));
        assertTrue(form.key(SDLK_TAB, 0, false));
        form.paint();
        assertNotNull(form.bounds("sign", "aktuell"));
        assertTrue(form.key(SDLK_RETURN, 0, true));
        assertTrue(form.sent.isEmpty());
        assertTrue(form.key(SDLK_RETURN, 0, false));
        assertEquals(List.of("aktuell"), form.sent);
    }
}
