package org.jadv.client.exploration;

import com.google.protobuf.ByteString;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import java.util.Set;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Compare the ground transform with jME's own projection in the actual docked viewport. */
@Tag("JADV-53")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class CameraRigTest {
    /** One synthetic visit with a distinct travel destination. */
    private final Actor self = new Actor("Ria", 31.5, 65.5, 90, "walk", .2, Set.of(), new Point(41, 12));
    /** First display of a wide rectangular level. */
    private final Patch patch = new Patch(0, 0, "?".repeat(Patch.SIDE * Patch.SIDE), ByteString.EMPTY, 301, 117);
    /** Test view in a window with a left and bottom dock plus menu. */
    private final Tools.Box box = new Tools.Box(240, 40, 760, 420);
    /** Independent view state per test. */
    private final CameraRig rig = new CameraRig();
    /** No graphical context or assets are needed to check the frustum. */
    private final Camera camera = new Camera(1, 1);

    /**
     * Check both the pointer mapping and the placement of that ground point in the framebuffer.
     * @param point expected position in metres
     * @param x design column in the window
     * @param y design row in the window
     * @param density physical pixels per design unit
     */
    private void check(Point point, double x, double y, double density) {
        Point actual = rig.ground(x, y);
        assertEquals(point.x(), actual.x(), 1e-10);
        assertEquals(point.y(), actual.y(), 1e-10);
        var pixel = camera.getScreenCoordinates(new Vector3f((float) point.x(), 0, (float) -point.y()));
        assertEquals(x * density, pixel.x, .01);
        assertEquals(camera.getHeight() - y * density, pixel.y, .01);
        assertTrue(pixel.z > 0 && pixel.z < 1);
        for (double elevation : new double[]{0, .64, 1.06, 2}) {
            var screen = rig.screen(point.x(), point.y(), elevation);
            var position = new Vector3f((float) point.x(), (float) elevation, (float) -point.y());
            var projected = camera.getScreenCoordinates(position);
            assertEquals(screen.x() * density, projected.x, .01);
            assertEquals(camera.getHeight() - screen.y() * density, projected.y, .01);
        }
    }

    /** Follow across a page, then change both the dock position and display density. */
    @Test void follow() {
        rig.accept(self, patch);
        rig.layout(1000, 600, box);
        assertEquals(box, rig.box());
        assertTrue(rig.following());
        assertNull(rig.free());
        assertEquals(100, rig.percent());
        double extent = rig.ground(621, 250).x() - self.x();
        for (int percent : new int[]{100, 50, 150}) {
            rig.zoom((percent - rig.percent()) / 10.0, 300, 103);
            assertEquals(percent, rig.percent());
            rig.apply(camera, 2000, 1200);
            assertTrue(camera.isParallelProjection());
            assertEquals(-Math.sin(Math.toRadians(48)), camera.getDirection().y, 1e-6);
            assertEquals(-Math.cos(Math.toRadians(48)), camera.getDirection().z, 1e-6);
            assertEquals(.24, camera.getViewPortLeft(), 1e-6);
            assertEquals(1, camera.getViewPortRight(), 1e-6);
            assertEquals(140 / 600.0, camera.getViewPortBottom(), 1e-6);
            assertEquals(560 / 600.0, camera.getViewPortTop(), 1e-6);
            check(new Point(31.5, 65.5), 620, 250, 2);
            assertEquals(extent * 100 / percent, rig.ground(621, 249).x() - self.x(), 1e-10);
            assertTrue(rig.ground(621, 249).y() > self.y());
        }
        rig.accept(new Actor("Ria", 32.25, 65.5, 0, "walk", .4, Set.of(), self.target()), patch);
        rig.layout(1200, 640, new Tools.Box(0, 40, 930, 600));
        rig.apply(camera, 1200, 640);
        assertEquals(150, rig.percent());
        check(new Point(32.25, 65.5), 465, 340, 1);
    }

    /** Double the ground extent and halve east and vertical magnification at every zoom.
     * Compare the normal viewport and the narrow dock limit on a double-density framebuffer.
     */
    @Test void worldMagnification() {
        rig.accept(self, patch);
        var ordinary = new Tools.Box(280, 42, 640, 642);
        var betweenDocks = new Tools.Box(500, 42, 200, 642);
        for (var area : new Tools.Box[]{ordinary, betweenDocks}) {
            rig.layout(1200, 684, area);
            double formerUnitsPerMetre = area == ordinary ? 684 / 6.7 : 200 / 2.4;
            for (int percent : new int[]{50, 100, 150}) {
                double east = self.x();
                double north = self.y();
                rig.zoom((percent - rig.percent()) / 10.0, 600, 300);
                rig.apply(camera, 2400, 1368);
                var midpoint = rig.screen(east, north, 0);
                double reduced = formerUnitsPerMetre * percent / 200;
                double yPerMetre = reduced * Math.cos(Math.toRadians(48));
                var unit = rig.screen(east + 1, north, 1);
                assertEquals(reduced, unit.x() - midpoint.x(), 1e-10);
                assertEquals(yPerMetre, midpoint.y() - unit.y(), 1e-10);
                var first = camera.getScreenCoordinates(new Vector3f((float) east, 0, (float) -north));
                var second = camera.getScreenCoordinates(new Vector3f((float) east + 1, 1, (float) -north));
                assertEquals(reduced * 2, second.x - first.x, .01);
                assertEquals(yPerMetre * 2, second.y - first.y, .01);
                check(new Point(east + 1, north), midpoint.x() + reduced, midpoint.y(), 2);
            }
        }
    }

    /** Free zoom keeps a non-central ground point fixed. Dragging moves it with the pointer. */
    @Test void freeZoomAndDrag() {
        rig.layout(1000, 600, box);
        rig.accept(self, patch);
        rig.pan(3, -32);
        assertEquals(new Point(34.5, 33.5), rig.free());
        var anchor = rig.ground(783, 105);
        for (int percent : new int[]{50, 100, 150, 150, 50}) {
            rig.zoom(percent == 50 ? -20 : 5, 783, 105);
            assertEquals(percent, rig.percent());
            assertFalse(rig.following());
            rig.apply(camera, 1500, 900);
            check(anchor, 783, 105, 1.5);
            rig.drag(-61, 43);
            rig.apply(camera, 1500, 900);
            check(anchor, 722, 148, 1.5);
            rig.drag(61, -43);
        }
        assertEquals(new Point(41, 12), self.target());
    }

    /** Repeated display updates and interface scaling leave a detached view alone. */
    @Test void detachedView() {
        rig.layout(1000, 600, box);
        rig.accept(self, patch);
        rig.pan(32, 3);
        rig.zoom(2.5, 783, 105);
        rig.apply(camera, 2000, 1200);
        Point centre = rig.centre();
        Point anchor = rig.ground(784, 106);
        var moved = new Actor("Ria", 39, 67, 0, "idle", 0, Set.of(), null);
        rig.accept(moved, new Patch(16, 8, patch.cells(), ByteString.EMPTY, patch.width(), patch.height()));
        rig.layout(500, 300, new Tools.Box(120, 20, 380, 210));
        rig.apply(camera, 2000, 1200);
        assertEquals(125, rig.percent());
        assertEquals(centre, rig.free());
        check(anchor, 392, 53, 4);
        rig.centrePlayer();
        rig.apply(camera, 2000, 1200);
        assertTrue(rig.following());
        check(new Point(39, 67), 310, 125, 4);
    }

    /** Clamp each axis to the actual level even when the viewport extends beyond its edge. */
    @Test void boundsAndWithdrawal() {
        rig.layout(1000, 600, box);
        rig.accept(self, patch);
        rig.drag(0, 0);
        rig.pan(Double.NaN, 0);
        rig.zoom(Double.NaN, 400, 400);
        assertTrue(rig.following());
        assertEquals(100, rig.percent());
        rig.pan(1000, 1000);
        assertEquals(300, (int) rig.free().x());
        assertEquals(116, (int) rig.free().y());
        rig.zoom(5, 900, 50);
        assertTrue(rig.free().x() < 301 && rig.free().y() < 117);
        rig.pan(-1000, -1000);
        assertEquals(new Point(0, 0), rig.free());
        assertTrue(rig.ground(box.x(), box.y()).x() < 0);
        rig.accept(self, null);
        rig.pan(3, 32);
        assertTrue(rig.following());
        rig.accept(self, patch);
        rig.pan(32, 3);
        assertEquals(new Point(63.5, 68.5), rig.free());
    }

    /** Even a narrow side slot or shallow strip can fit a two-metre player at maximum zoom. */
    @Test void tightDocks() {
        rig.accept(self, patch);
        for (var area : new Tools.Box[]{new Tools.Box(0, 40, 1280, 112), new Tools.Box(400, 40, 200, 580)}) {
            rig.layout(1280, 620, area);
            for (int percent : new int[]{50, 100, 150}) {
                rig.zoom((percent - rig.percent()) / 10.0, 500, 80);
                rig.apply(camera, 1280, 620);
                check(rig.centre(), area.x() + area.width() * .5, area.y() + area.height() * .5, 1);
                var head = camera.getScreenCoordinates(new Vector3f(31.5f, 2, -65.5f));
                assertTrue(head.y < 620 - area.y());
                var side = camera.getScreenCoordinates(new Vector3f(32.2f, 0, -65.5f));
                assertTrue(side.x < area.x() + area.width());
            }
        }
    }
}
