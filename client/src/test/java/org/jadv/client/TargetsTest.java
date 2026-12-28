package org.jadv.client;

import java.util.List;
import java.util.Set;
import org.jadv.protocol.Actor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Observer-local attack and focus. */
@Tag("JADV-88")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class TargetsTest {
    /** Create one candidate at the shared target position.
     * @param key alias
     * @param name displayed name
     * @param relation attitude to observer
     * @return one overlap */
    private Actor actor(long key,String name,int relation) {
        return new Actor(name,2,2,0,"idle",0,Set.of(),null,key,relation);
    }

    /** Friendly protection, cycling and invalidation even across missed frames. */
    @Test void visible() {
        var t=new Targets("Ana");
        var first=actor(3,"Wolf",-1);
        t.update(List.of(actor(0,"Ana",0),actor(0,"Fern",-1),first,actor(4,"Bär",-2),actor(5,"Helfer",1)));
        t.select("Fern");
        assertEquals("",t.selected());
        t.cycle(false);
        assertEquals(3,t.attack());
        t.pin();
        t.cycle(true);
        assertEquals(4,t.attack());
        t.select("Helfer");
        assertEquals(0,t.attack());
        t.protect=false;
        assertEquals(5,t.attack());
        t.recall();
        t.inspect("Wolf");
        t.update(List.of(actor(13,"Wolf",-1)));
        assertNull(t.refresh(first));
        t.recall();
        assertEquals(0,t.attack());
        assertNull(t.hover());
        assertNull(t.focus());
        assertNull(t.target());
        t.select("Wolf");
        t.update(List.of());
        assertEquals(0,t.attack());
    }

    /** Only validated, distinct server addresses survive a history rewrite. */
    @Test @Tag("JADV-37") void serverHistory() {
        var url="ws://127.0.0.1:8080";
        assertEquals(List.of(url),Login.recent(
                List.of("invalid","wss://user:secret@example.invalid"," "+url,url,"ws://example.invalid")));
    }

    /** A lost reply leaves only private, read-only receipt requests for a replacement screen. */
    @Test void bookingRecovery() {
        var checks=new BookingChecks();
        checks.track(org.jadv.protocol.Wizard.data("action","market","mode","confirm","key","cart"));
        checks.track(org.jadv.protocol.Wizard.data("action","workshop","mode","finish","key","smith","unit",4));
        checks.track(checks.job);
        checks.track(org.jadv.protocol.Wizard.data("action","workshop","mode","menu"));
        assertEquals("receipt",org.jadv.protocol.Wizard.text(checks.cart,"mode"));
        assertEquals("cart",org.jadv.protocol.Wizard.text(checks.cart,"key"));
        assertEquals("receipt",org.jadv.protocol.Wizard.text(checks.job,"mode"));
        assertEquals(4,org.jadv.protocol.Wizard.index(checks.job,"unit"));
        checks.track(org.jadv.protocol.Wizard.data("action","occupation","mode","gather","key","mine"));
        assertEquals("mine",org.jadv.protocol.Wizard.text(checks.job,"key"));
        assertEquals("receipt",org.jadv.protocol.Wizard.text(checks.job,"mode"));
        assertNull(new BookingChecks().job);
    }

    /** Two namesakes remain individually selectable. Neither a replacement nor
     * a borrowed appearance inherits the previous selection or focus. */
    @Test @Tag("JADV-149") void namesakes() {
        var targets=new Targets("Ana");
        var a=actor(1,"Wache",-1);
        var b=actor(2,"Wache",-1);
        targets.update(List.of(a,b));
        assertEquals("#1  Wache", targets.label(a));
        assertEquals("#2  Wache", targets.label(b));
        targets.select("Wache");
        assertEquals(0,targets.attack());
        targets.select(b.key());
        targets.pin();
        assertEquals(2,targets.attack());
        targets.cycle(false);
        assertEquals(1,targets.attack());
        targets.recall();
        assertEquals(2,targets.attack());
        targets.update(List.of(a,actor(3,"Wache",-1)));
        assertEquals(0,targets.attack());
        targets.recall();
        assertEquals("",targets.key());
        var shared=new Actor("Wache",2,2,0,"idle",0,Set.of(),null,0,0,4);
        targets.update(List.of(shared));
        assertNull(targets.actor(shared.key()));
        assertNull(targets.actor("Wache"));
    }
    /** Use an asymmetrically docked view so ignoring the menu or side tool changes the hit.
     * @return test camera with the shared position at 600 / 300 */
    private CameraRig camera() {
        var rig = new CameraRig();
        rig.layout(1000, 620, new Tools.Box(200, 80, 800, 440));
        rig.accept(actor(0, "Ana", 0), null);
        return rig;
    }

    /** Selection and pinned focus fit above the status even in a deeply docked workspace. */
    @Test void compactFocus() {
        var rig = camera();
        rig.layout(800, 620, new Tools.Box(0, 0, 280, 120));
        var panel = new TargetPanel("Ana");
        panel.update(List.of(actor(0, "Ana", 0), actor(2, "Wolf", -1)), rig);
        panel.key(SDLK_S, false);
        panel.key(SDLK_F, false);
        panel.key(SDLK_TAB, false);
        var image = new java.awt.image.BufferedImage(280, 120, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            panel.draw(g);
            assertTrue(java.util.Arrays.stream(image.getRGB(8, 18, 75, 17, null, 0, 75))
                    .anyMatch(rgb -> rgb == DeskView.GOLD.getRGB()));
        } finally {
            g.dispose();
        }
    }

    /** Overlapping markers lead to an explicit selection. Keep the primary target and focus independent. */
    @Test @Tag("JADV-50") void overlap() {
        var panel = new TargetPanel("Ana");
        var rig = camera();
        var first = actor(1, "Wache", -1);
        var second = actor(2, "Wache", -1);
        var self = actor(0, "Ana", 0);
        var release = List.of(first, self, second);
        assertTrue(panel.update(release, rig));
        assertFalse(panel.update(release, rig));
        assertTrue(panel.hover(600, 300));
        assertFalse(panel.hover(600, 300));
        assertTrue(panel.hover(-1, -1));
        assertFalse(panel.click(400, 290, false));
        assertTrue(panel.click(600, 300, false));
        assertTrue(panel.popup());
        assertNull(panel.target());
        assertTrue(panel.key(SDLK_UP, false));
        assertTrue(panel.key(SDLK_RETURN, false));
        assertEquals(second, panel.target());
        assertFalse(panel.popup());
        assertTrue(panel.key(SDLK_F, false));
        assertTrue(panel.key(SDLK_S, false));
        assertEquals(self.key(), panel.selected());
        assertEquals(0, panel.attack());
        assertTrue(panel.key(SDLK_TAB, false));
        assertEquals(first.key(), panel.selected());
        assertTrue(panel.key(SDLK_TAB, true));
        assertEquals(second.key(), panel.selected());
        assertTrue(panel.key(SDLK_ESCAPE, false));
        assertFalse(panel.key(SDLK_ESCAPE, false));
        assertTrue(panel.key(SDLK_F, true));
        assertEquals(2, panel.attack());

        assertTrue(panel.click(600, 300, false));
        var apart = new Actor("Wache", 4, 2, 0, "idle", 0, Set.of(), null, 2, -1);
        assertTrue(panel.update(List.of(first, self, apart), rig));
        assertFalse(panel.popup());
        assertSame(apart, panel.target());
        assertEquals(2, panel.attack());
    }

    /** Two bodies still intercept the same pointer after the presentation group has split. */
    @Test @Tag("JADV-50") void splitGroup() {
        var panel = new TargetPanel("Ana");
        var rig = camera();
        var first = actor(1, "Wache", -1);
        var near = new Actor("Wache", 2, 2.71, 0, "idle", 0, Set.of(), null, 2, -1);
        var far = new Actor("Wache", 2, 2.73, 0, "idle", 0, Set.of(), null, 2, -1);
        panel.update(List.of(first, near), rig);
        assertTrue(panel.click(600, 250, true));
        assertTrue(panel.popup());
        panel.update(List.of(first, far), rig);
        assertFalse(panel.popup());
        assertTrue(panel.click(600, 250, true));
        assertTrue(panel.popup());
        assertNull(panel.target());
    }

    /** Losing either the candidate or its current permission aborts the pending choice and action. */
    @Test @Tag("JADV-149") void staleContext() {
        var panel = new TargetPanel("Ana");
        var rig = camera();
        var first = actor(1, "Wache", -1);
        var second = actor(2, "Wache", -1);
        var replacement = actor(3, "Wache", -1);
        panel.update(List.of(first, second), rig);
        assertTrue(panel.click(600, 300, true));
        assertTrue(panel.key(SDLK_DOWN, false));
        panel.update(List.of(first, replacement), rig);
        assertFalse(panel.popup());
        assertFalse(panel.key(SDLK_RETURN, false));
        assertNull(panel.target());
        assertEquals(0, panel.requestedAttack());

        panel.click(600, 300, true);
        panel.click(620, 356, false);
        assertTrue(panel.popup());
        assertEquals(replacement, panel.target());
        assertEquals(0, panel.requestedAttack());
        panel.key(SDLK_DOWN, false);
        var denied = new Actor("Wache", 2, 2, 0, "idle", 0, Set.of(), null, 0, 0, 3);
        panel.update(List.of(first, denied), rig);
        assertFalse(panel.popup());
        assertNull(panel.target());
        assertFalse(panel.key(SDLK_RETURN, false));
        assertEquals(0, panel.requestedAttack());
        panel.click(600, 300, true);
        panel.key(SDLK_RETURN, false);
        panel.key(SDLK_ESCAPE, false);
        panel.key(SDLK_F, true);
        assertSame(first, panel.target());
        panel.update(List.of(second), rig);
        panel.key(SDLK_F, true);
        assertNull(panel.target());
    }

    /** Attack requires a separate context action and a matching observation, even after opt-out. */
    @Test void protection() {
        var panel = new TargetPanel("Ana");
        var rig = camera();
        var friend = actor(9, "Hilfe", 1);
        panel.update(List.of(friend), rig);
        assertTrue(panel.protect());
        panel.click(600, 300, true);
        assertEquals(0, panel.attack());
        panel.click(610, 356, false);
        assertEquals(0, panel.requestedAttack());
        panel.toggleProtection();
        assertFalse(panel.protect());
        panel.click(600, 300, true);
        assertEquals(0, panel.requestedAttack());
        panel.click(610, 356, false);
        assertEquals(9, panel.requestedAttack());
        assertEquals(0, panel.requestedAttack());
        panel.click(600, 300, true);
        panel.key(SDLK_DOWN, false);
        panel.key(SDLK_KP_ENTER, false);
        panel.update(List.of(actor(10, "Hilfe", 1)), rig);
        assertEquals(0, panel.requestedAttack());
        assertEquals("", panel.selected());
    }

    /** Include borrowed and off-camera appearances, scroll both lists and draw the selected row. */
    @Test @Tag("JADV-50") void surroundings() {
        var rig = camera();
        var panel = new TargetPanel("Ana");
        var actors = new java.util.ArrayList<Actor>();
        actors.add(new Actor("Wache", 2, 2, 0, "idle", 0, Set.of(), null, 0, 0, 24));
        for (int i = 1; i <= 12; i++) actors.add(actor(i, "Wache", -1));
        actors.add(new Actor("Wache", 30, 30, 0, "idle", 0, Set.of(), null, 13, -1));
        var body = new Tools.Box(4, 50, 180, 78);
        panel.update(actors, rig);
        panel.row(8, 80, body, true);
        assertFalse(panel.popup());
        assertNull(panel.target());
        panel.row(8, 105, body, true);
        assertTrue(panel.popup());
        assertEquals(1, panel.attack());
        assertTrue(panel.key(SDLK_ESCAPE, false));
        assertFalse(panel.popup());
        panel.scroll(50);
        panel.row(8, 105, body, false);
        assertEquals(13, panel.attack());
        panel.click(600, 300, false);
        panel.scroll(11);
        var image = new java.awt.image.BufferedImage(1000, 620, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            panel.surroundings(g, body);
            panel.draw(g);
            panel.drawPopup(g);
            assertEquals(DeskView.GOLD.getRGB(), image.getRGB(5, 102));
            assertEquals(DeskView.GOLD.getRGB(), image.getRGB(601, 495));
            panel.click(610, 495, false);
            assertFalse(panel.popup());
            assertEquals(12, panel.attack());
            panel.update(List.of(), rig);
            assertNull(panel.target());
            assertFalse(panel.click(600, 300, false));
        } finally {
            g.dispose();
        }
    }
}
