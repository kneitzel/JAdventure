package org.jadv.client.meadow;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Distinguish the last local click from a still visible older reply. */
@Tag("JADV-09")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class MeadowFeedbackTest {
    /** One isolated feedback frame, without game entities.
     * @param reply most recent answered command
     * @return test snapshot
     */
    private static Frame frame(String reply) {
        return new Frame(1, List.of(), Map.of("shield", new Point(4, 5)), Map.of("shield", "shield"),
                Set.of(), "walk", "", reply);
    }

    /** Overriding a destination clears the previous message until the new command is resolved. */
    @Test void correction() {
        var input = new MeadowFeedback();
        input.sent(new Command("move", "first", null, 2, 1), frame(""), 0);
        assertEquals(new Point(2, 1), input.update(frame(""), null, 1));
        input.sent(new Command("move", "next", null, 3, 5), frame("first"), 2);
        assertEquals(new Point(3, 5), input.update(frame("first"), new Point(2, 1), 3));
        assertEquals("Ziel angefragt …", input.message("Unbekannter Gegenstand"));
        assertNull(input.update(frame("next"), null, 4));
        assertEquals("Ziel nicht erreichbar", input.message("Ziel nicht erreichbar"));
    }

    /** Gait changes do not discard an outstanding pickup or reveal an unconfirmed outcome. */
    @Test void travel() {
        var input = new MeadowFeedback();
        input.sent(new Command("take", "pick", "shield", 0, 0), frame(""), 0);
        input.sent(new Command("run", "pace", null, 0, 0), frame(""), 1);
        assertEquals(new Point(4, 5), input.update(frame("pace"), null, 2));
        assertEquals(new Point(4, 5), input.update(frame("pace"), new Point(4, 5), 3));
        assertEquals("Aufnahme unterwegs …", input.message("Alt"));
        assertNull(input.update(frame("pick"), null, 4));
        assertEquals("Bereits aufgenommen", input.message("Bereits aufgenommen"));
        input.sent(new Command("move", "late", null, 2, 1), frame("pick"), 5);
        assertNull(input.update(frame("pick"), null, 2_000_000_005L));
    }

    /** Travelling keeps a newer refusal visible without repeating a previous failure. */
    @Test void refusalDuringPickup() {
        var input = new MeadowFeedback();
        var target = new Point(4, 5);
        var old = new Frame(1, List.of(), Map.of("shield", target), Map.of("shield", "shield"),
                Set.of(), "walk", "Alter Fehler", "old");
        input.sent(new Command("take", "pick", "shield", 0, 0), old, 0);
        input.update(old, target, 1);
        assertEquals("Aufnahme unterwegs …", input.message(old.notice()));
        input.sent(new Command("equip", "wear", "sword", 0, 0), old, 2);
        var refusal = new Frame(2, List.of(), old.ground(), old.types(), Set.of(),
                "walk", "Speichern fehlgeschlagen", "wear");
        for (long now : new long[]{3, 4}) {
            assertEquals(target, input.update(refusal, target, now));
            assertEquals("Speichern fehlgeschlagen · Aufnahme unterwegs …", input.message(refusal.notice()));
        }
        assertNull(input.update(frame("pick"), null, 5));
        assertEquals("Schild aufgenommen", input.message("Schild aufgenommen"));
    }

    /** Minimum-width inventory leaves 184 units, of which 24 are padding. */
    @Test void compact() {
        var g = new BufferedImage(200, 128, BufferedImage.TYPE_INT_RGB).createGraphics();
        try {
            var text = "Bereits aufgenommen · 2 von 2 online · Gehen";
            var rows = MeadowFeedback.lines(g, text, 160);
            assertTrue(rows.size() > 1);
            assertEquals(text, String.join(" ", rows));
        } finally {
            g.dispose();
        }
    }
}
