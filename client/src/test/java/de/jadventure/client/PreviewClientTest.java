package de.jadventure.client;

import com.google.protobuf.InvalidProtocolBufferException;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify the generated preview frame and camera transforms without a window.
 *
 * <p>Decode the packaged example to project its actor and terrain extent. Exercise
 * viewport resize, anchored zoom and follow mode, then discard the detached camera
 * when the view ends.</p>
 */
final class PreviewClientTest {
    /**
     * The preview starts from generated protocol coordinates and clamps panning to its extent.
     * @throws InvalidProtocolBufferException if the generated frame cannot be decoded
     */
    @Test
    @Tag("JADV-218")
    void appliesGeneratedActorAndTerrainExtent() throws InvalidProtocolBufferException {
        var rig = new CameraRig();
        PreviewFrame.apply(PreviewFrame.example(), rig);

        assertEquals(new CameraRig.Point(16, 12), rig.centre());
        assertTrue(rig.following());
        rig.drag(40, 0);
        rig.zoom(1, 200, 200);
        assertEquals(new CameraRig.Point(16, 12), rig.centre());
        assertEquals(100, rig.percent());
        rig.pan(100, 100);
        assertEquals(new CameraRig.Point(Math.nextDown(32.0), Math.nextDown(24.0)), rig.centre());
        assertFalse(rig.following());
        rig.centrePlayer();
        assertEquals(new CameraRig.Point(16, 12), rig.centre());
        assertTrue(rig.following());
    }

    /**
     * Projection and mouse picking agree and a wheel step narrows the jME view.
     * @throws InvalidProtocolBufferException if the generated frame cannot be decoded
     */
    @Test
    @Tag("JADV-218")
    void projectsGroundAndZoomsTheViewport() throws InvalidProtocolBufferException {
        var rig = new CameraRig();
        PreviewFrame.apply(PreviewFrame.example(), rig);
        rig.layout(960, 600, new CameraRig.Viewport(20, 40, 900, 520));
        var click = rig.screen(18, 13, 0);
        var ground = rig.ground(click.x(), click.y());
        assertEquals(18, ground.x(), .000001);
        assertEquals(13, ground.y(), .000001);
        var camera = new Camera(960, 600);
        rig.apply(camera, 960, 600);
        float initial = camera.getFrustumRight();
        rig.zoom(1, click.x(), click.y());
        rig.apply(camera, 960, 600);
        assertEquals(110, rig.percent());
        assertTrue(camera.isParallelProjection());
        assertTrue(camera.getFrustumRight() < initial);
    }

    /** Following and zoom keep the player at the docked midpoint after a chunk crossing and resize. */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/K")
    void followsTheLatestPlayerInsideTheResizedDock() {
        var rig = new CameraRig();
        rig.layout(1000, 600, new CameraRig.Viewport(240, 40, 760, 420));
        rig.accept(31.5, 65.5, 96, 96);
        rig.zoom(4, 300, 103);
        assertEquals(140, rig.percent());
        assertEquals(new CameraRig.Point(31.5, 65.5), rig.ground(620, 250));

        rig.accept(32.5, 65.5, 96, 96);
        rig.layout(1200, 640, new CameraRig.Viewport(0, 40, 930, 600));
        var camera = new Camera(1, 1);
        rig.apply(camera, 2400, 1280);
        var projected = camera.getScreenCoordinates(new Vector3f(32.5f, 0, -65.5f));
        assertEquals(930, projected.x, .01);
        assertEquals(600, projected.y, .01);
        assertTrue(rig.following());
        assertEquals(140, rig.percent());
        assertEquals(new CameraRig.Point(32.5, 65.5), rig.ground(465, 340));
    }

    /** Free zoom keeps the ground under an off-centre cursor fixed up to the zoom and terrain limits. */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/K")
    void preservesAnOffCentreFreeZoomAnchorAndClampsTheCamera() {
        var rig = new CameraRig();
        rig.layout(1000, 600, new CameraRig.Viewport(240, 40, 760, 420));
        rig.accept(31.5, 65.5, 96, 96);
        rig.lookAt(50.5, 42.5);
        var anchor = rig.ground(783, 105);
        rig.zoom(100, 783, 105);
        assertEquals(150, rig.percent());
        assertEquals(anchor.x(), rig.ground(783, 105).x(), .000001);
        assertEquals(anchor.y(), rig.ground(783, 105).y(), .000001);
        rig.zoom(-100, 783, 105);
        assertEquals(50, rig.percent());
        assertEquals(anchor.x(), rig.ground(783, 105).x(), .000001);
        assertEquals(anchor.y(), rig.ground(783, 105).y(), .000001);

        rig.drag(-61, 43);
        assertEquals(anchor.x(), rig.ground(722, 148).x(), .000001);
        assertEquals(anchor.y(), rig.ground(722, 148).y(), .000001);
        rig.lookAt(200, -1);
        assertEquals(new CameraRig.Point(Math.nextDown(96.0), 0), rig.centre());
        rig.pan(-200, 200);
        assertEquals(new CameraRig.Point(0, Math.nextDown(96.0)), rig.centre());

        rig.accept(32.5, 65.5, 96, 96);
        assertFalse(rig.following());
        rig.centrePlayer();
        assertEquals(new CameraRig.Point(32.5, 65.5), rig.centre());
    }

    /** Losing the terrain grant drops the old camera bounds and requires a new player position. */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/K")
    void discardsTheDetachedCameraOnViewLoss() {
        var rig = new CameraRig();
        rig.layout(960, 600, new CameraRig.Viewport(0, 40, 900, 520));
        rig.accept(31.5, 65.5, 96, 96);
        rig.zoom(2, 300, 190);
        rig.lookAt(48.5, 63.5);
        assertFalse(rig.following());

        rig.clearTerrain();
        rig.lookAt(10, 10);
        rig.drag(40, 10);
        assertTrue(rig.following());
        assertEquals(new CameraRig.Point(0, 0), rig.centre());
        assertEquals(120, rig.percent());

        rig.accept(4.5, 6.5, 12, 9);
        assertTrue(rig.following());
        assertEquals(new CameraRig.Point(4.5, 6.5), rig.centre());
        rig.lookAt(18, 11);
        assertEquals(new CameraRig.Point(Math.nextDown(12.0), Math.nextDown(9.0)), rig.centre());
    }
}
