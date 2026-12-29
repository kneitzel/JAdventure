package org.jadv.client.workspace;

import java.nio.file.Path;
import java.util.List;
import org.jadv.client.render.quality.AnimationQuality;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.client.render.scene.MeadowScene;
import org.jadv.client.social.SocialTools;
import org.jadv.client.workspace.tools.Tools;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.jadv.client.workspace.tools.Tools.Action.*;
import static org.jadv.client.workspace.tools.Tools.Tool.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Workspace interactions use logical coordinates, even over transparent content. */
@Tag("JADV-44") @Tag("JADV-45") @Tag("JADV-88")
@ResourceLock(Resources.SYSTEM_PROPERTIES)
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class DeskTest {
    /** Make a disposable model and return a ready view.
     * @param home isolated home
     * @return default workspace
     */
    private static Desk desktop(Path home) {
        String previous = System.setProperty("user.home", home.toString());
        try {
            var desk = new Desk(Tools.local("Robin"), "Robin");
            desk.layout(1100, 660, 100);
            return desk;
        } finally {
            System.setProperty("user.home", previous);
        }
    }

    /** Exercise a complete click.
     * @param desk recipient
     * @param x design column
     * @param y design row
     * @return resulting action
     */
    private static Tools.Action click(Desk desk, int x, int y) {
        desk.press(x, y);
        return desk.release(x, y);
    }

    /** World indicators pass clicks through, transparent tools and open menus block them.
     * @param home isolated profile
     */
    @Test void priority(@TempDir Path home) {
        var desk = desktop(home);
        assertEquals(WORLD, click(desk, 30, 20));
        assertEquals(WORLD, click(desk, 250, 160));
        desk.press(840, 16);
        desk.release(220, 100);
        for (int i = 0; i < 3; i++) assertEquals(OPACITY, click(desk, 415, 100));
        assertEquals(30, desk.group(INVENTORY).opacity());
        assertEquals(HANDLED, click(desk, 250, 160));
        click(desk, 30, -20);
        assertFalse(desk.getControls().stream().anyMatch(c -> SocialTools.handles(c.tool())));
        assertEquals(SHOW, click(desk, 40, 54));
        assertEquals(WORLD, click(desk, 250, 160));
        assertEquals(VIEW, click(desk, 30, -20));
        assertEquals(DISMISS, click(desk, 410, 260));
        desk.key(SDLK_TAB, false);
        assertEquals(VIEW, desk.key(SDLK_RETURN, false));
        assertEquals(HANDLED, desk.key(SDLK_ESCAPE, false));
        assertNull(desk.popup);
        assertEquals(LEAVE, desk.key(SDLK_ESCAPE, false));
    }

    /** Both side docks and the menu keep their original scale and hit regions.
     * @param home isolated profile
     */
    @Test void sideDockSize(@TempDir Path home) {
        var desk = desktop(home);
        desk.getTools().dock(MAP, Tools.Dock.LEFT);
        desk.layout(1200, 684, 100);
        assertEquals(1200, desk.width);
        assertEquals(684, desk.height + Desk.BAR);
        assertEquals(42, Desk.BAR);
        assertEquals(280, desk.group(MAP).box().width());
        assertEquals(280, desk.group(INVENTORY).box().width());
        assertEquals(0, desk.group(MAP).box().x());
        assertEquals(920, desk.group(INVENTORY).box().x());
        assertEquals(VIEW, click(desk, 30, -20));
        assertEquals(DISMISS, click(desk, 610, 375));
        desk.layout(520, 360, 125);
        assertEquals(494, desk.width);
        assertEquals(342, desk.height + Desk.BAR);
    }

    /** The options row accepts pointer and keyboard input like the other window commands.
     * @param home isolated profile
     */
    @Test void modelQuality(@TempDir Path home) {
        var desk = desktop(home);
        desk.modelQuality(ModelQuality.HIGH);
        assertEquals(OPTIONS, click(desk, 143, -20));
        var control = desk.getControls().stream().filter(c -> c.action() == MODEL_QUALITY).findFirst().orElseThrow();
        assertTrue(control.label().contains("Hoch"));
        assertEquals(MODEL_QUALITY, click(desk, 145, 197));
        desk.modelQuality(ModelQuality.SIMPLE);
        assertEquals(OPTIONS, click(desk, 143, -20));
        for (int i = 0; i < 5; i++) desk.key(SDLK_TAB, false);
        assertEquals(MODEL_QUALITY, desk.key(SDLK_RETURN, false));
    }

    /** Both quality controls are separate mouse and keyboard destinations.
     * @param home isolated profile
     */
    @Test void animationQuality(@TempDir Path home) {
        var desk = desktop(home);
        desk.modelQuality(ModelQuality.HIGH);
        desk.animationQuality(AnimationQuality.SIMPLE);
        assertEquals(OPTIONS, click(desk, 143, -20));
        var controls = desk.getControls().stream()
                .filter(c -> c.action() == MODEL_QUALITY || c.action() == ANIMATION_QUALITY).toList();
        assertEquals(List.of("Modellqualität · Hoch", "Animationsqualität · Einfach"),
                controls.stream().map(Desk.Control::label).toList());
        assertEquals(ANIMATION_QUALITY, click(desk, 145, 234));
        desk.animationQuality(AnimationQuality.HIGH);
        assertEquals(OPTIONS, click(desk, 143, -20));
        for (int i = 0; i < 6; i++) desk.key(SDLK_TAB, false);
        assertEquals(ANIMATION_QUALITY, desk.key(SDLK_RETURN, false));
    }

    /** Dragging commits only at release. Focus loss and Escape leave the old layout intact.
     * @param home isolated profile
     */
    @Test void drag(@TempDir Path home) {
        var desk = desktop(home);
        var before = desk.getTools().groups();
        for (int i = 0; i < 3; i++) {
            desk.press(840, 16);
            desk.motion(220, 100);
            assertNotNull(desk.preview);
            if (i == 0) desk.cancel();
            if (i == 1) desk.key(SDLK_ESCAPE, false);
            if (i == 2) desk.layout(1100, 660, 100);
            desk.release(220, 100);
            assertEquals(before, desk.getTools().groups());
        }
        desk.press(840, 16);
        desk.release(220, 100);
        assertEquals(Tools.Dock.FREE, desk.group(INVENTORY).dock());
        assertEquals(2, desk.getTools().groups().size());
        desk.press(220, 100);
        desk.release(850, 12);
        assertEquals(2, desk.group(INVENTORY).tabs().size());
        assertEquals(NEXT, click(desk, 1010, 16));
        assertNotNull(desk.group(EQUIPMENT));
    }

    /** A covered title cannot accept a drop, including underneath a translucent tool.
     * @param home isolated profile
     */
    @Test void overlap(@TempDir Path home) {
        for (int opacity : new int[]{30, 100}) {
            var desk = desktop(home);
            desk.getTools().move(MAP, 100, 140);
            desk.getTools().move(JOURNAL, 100, 80);
            desk.getTools().opacity(JOURNAL, opacity);
            desk.layout(1100, 660, 100);
            desk.press(840, 16);
            desk.release(130, 150);
            assertEquals(1, desk.group(INVENTORY).tabs().size());
            assertEquals(1, desk.group(MAP).tabs().size());
        }
    }

    /** Check the empty space separating the three status rows at minimum world height.
     * @param home isolated profile
     */
    @Test void compact(@TempDir Path home) {
        var desk = desktop(home);
        desk.getTools().dock(EVENTS, Tools.Dock.BOTTOM);
        desk.layout(520, 360, 125);
        assertEquals(112, desk.getTools().world().height());
        var image = new java.awt.image.BufferedImage(desk.width, desk.height + Desk.BAR,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            new DeskView(desk).draw(graphics);
        } finally {
            graphics.dispose();
        }
        for (int y : new int[]{8, 44, 82}) assertNotEquals(0, image.getRGB(33, Desk.BAR + y));
        for (int y : new int[]{36, 73}) assertEquals(0, image.getRGB(33, Desk.BAR + y));
    }

    /** Tool scaling leaves vertical zoom and camera position and direction unchanged.
     * @param home isolated profile
     */
    @Test void camera(@TempDir Path home) {
        var desk = desktop(home);
        var camera = new com.jme3.renderer.Camera(1100, 660);
        MeadowScene.frame(camera, 0, 1, 0, 1);
        var eye = camera.getLocation().clone();
        var direction = camera.getDirection().clone();
        float zoom = camera.getFrustumTop();
        for (int scale = 75; scale <= 200; scale += 25) {
            desk.layout(1100, 660, scale);
            var box = desk.getTools().world();
            MeadowScene.frame(camera, 0, box.width() / (float) desk.width, 0, box.height() / (float) (desk.height + Desk.BAR));
            assertEquals(eye, camera.getLocation());
            assertEquals(direction, camera.getDirection());
            assertEquals(zoom, camera.getFrustumTop());
        }
    }

    /** Docks grow towards the world, reset works even in a small workspace.
     * @param home isolated profile
     */
    @Test void bounds(@TempDir Path home) {
        var desk = desktop(home);
        desk.press(830, 607);
        desk.release(760, 607);
        assertEquals(350, desk.group(INVENTORY).box().width());
        assertEquals(FOLD, click(desk, 1060, 16));
        assertTrue(desk.group(INVENTORY).collapsed());
        desk.layout(520, 360, 200);
        assertEquals(494, desk.width);
        assertEquals(300, desk.height);
        assertEquals(OPTIONS, click(desk, 125, -20));
        assertEquals(RESET, click(desk, 125, 125));
        assertFalse(desk.group(INVENTORY).collapsed());
        assertEquals(HIDE, click(desk, desk.width - 12, 12));
        assertEquals(EQUIPMENT, desk.getTools().groups().getFirst().active());
    }
}
