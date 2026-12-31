package de.jadventure.client;

import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;

/**
 * Project one active view onto a north-up orthographic viewport.
 *
 * <p>Feed the released player position and level extent to {@link #accept(double, double, int, int)}
 * and the current dock layout to {@link #layout(int, int, Viewport)}. Apply the result
 * to the camera once per update. {@link #ground(double, double)} and
 * {@link #screen(double, double, double)} use the same scale when translating pointer
 * coordinates and placing overlays.
 * Pan and zoom change this local camera. Following the player can be restored with
 * {@link #centrePlayer()}, and {@link #clearTerrain()} releases the previous area's bounds.</p>
 */
final class CameraRig {
    /** Camera pitch above the ground in radians. */
    private static final double PITCH = Math.toRadians(48);
    /** Projected length of one metre north on the ground. */
    private static final double NORTH = Math.sin(PITCH);
    /** Standard projection magnification relative to the original game view. */
    private static final double WORLD_SCALE = .5;
    /** Whole window width in design units. */
    private int width;
    /** Whole window height in design units, including the menu. */
    private int height;
    /** Absolute playable rectangle including the menu offset, before floating tools. */
    private Viewport box;
    /** Ground position of the most recently displayed player. */
    private Point player = new Point(0, 0);
    /** Detached camera position, or null while following the player. */
    private Point free;
    /** East boundary in metres, zero without a terrain release. */
    private int east;
    /** North boundary in metres, zero without a terrain release. */
    private int north;
    /** Magnification as a percentage, retaining fractional wheel input. */
    private double zoom = 100;

    /**
     * Reframe the view without changing the world anchor or zoom.
     * @param w design width of the window
     * @param h design height of the window
     * @param box available area in design units measured from the window's top left
     */
    public void layout(int w, int h, Viewport box) {
        width = w;
        height = h;
        this.box = box;
    }

    /**
     * Track a new player position even while looking elsewhere. A lost or replaced level
     * invalidates the detached camera. Crossing a page in the same level leaves it intact.
     * @param x displayed player position in metres east
     * @param y displayed player position in metres north
     * @param w released east boundary in metres
     * @param h released north boundary in metres
     */
    void accept(double x, double y, int w, int h) {
        player = new Point(x, y);
        if (east != w || north != h) centrePlayer();
        east = w;
        north = h;
    }

    /** Locate the active zoom reference.
     * @return current centre on the ground in metres east and north */
    public Point centre() {
        return following() ? player : free;
    }

    /** Identify the camera mode.
     * @return whether the camera tracks the player */
    public boolean following() {
        return free == null;
    }

    /** Round the visible zoom label.
     * @return magnification rounded for the status display */
    public int percent() {
        return (int) Math.round(zoom);
    }

    /** Follow the most recent player position at the current zoom. */
    public void centrePlayer() {
        free = null;
    }

    /** Forget the old ground bounds and camera position when the personal view loses its base. */
    void clearTerrain() {
        east = 0;
        north = 0;
        player = new Point(0, 0);
        centrePlayer();
    }

    /**
     * Detach the camera at a selected map coordinate within the released terrain extent.
     * @param x absolute ground coordinate in metres east
     * @param y absolute ground coordinate in metres north
     */
    void lookAt(double x, double y) {
        if (east == 0 || north == 0 || !Double.isFinite(x) || !Double.isFinite(y)) return;
        free = boundedPoint(x, y);
    }

    /**
     * Crop the full window when tools dock. Reserve enough space to fit the player even
     * at maximum zoom in a shallow or narrow remainder.
     * @return design units per metre perpendicular to the viewing direction
     */
    private double scale() {
        double base = Math.max(height / 6.7, width / 30.0);
        double fit = Math.min(box.height() / 4.8, box.width() / 2.4);
        return Math.min(base, fit) * WORLD_SCALE * zoom / 100;
    }

    /**
     * Intersect a pointer ray with the zero-height ground plane. Unclipped corners
     * can be used to crop the terrain mesh without granting any terrain access.
     * @param x design column from the left of the window
     * @param y design row from the top of the window
     * @return ground position, possibly outside the level
     */
    public Point ground(double x, double y) {
        double unit = scale();
        return new Point(centre().x() + (x - box.x() - box.width() * .5) / unit,
                centre().y() + (box.y() + box.height() * .5 - y) / (unit * NORTH));
    }

    /**
     * Project a point into the same window coordinates used by the pointer and labels.
     * @param x metres east
     * @param y metres north
     * @param height metres above the ground
     * @return unclipped column and row from the top left in design units
     */
    public Point screen(double x, double y, double height) {
        double unit = scale();
        return new Point(box.x() + box.width() * .5 + (x - centre().x()) * unit,
                box.y() + box.height() * .5 - ((y - centre().y()) * NORTH + height * Math.cos(PITCH)) * unit);
    }

    /**
     * Magnify about the player while following, otherwise keep the ground under the
     * pointer fixed until the camera centre reaches a level boundary.
     * @param delta wheel notches, positive to zoom in
     * @param cursorX design column from the left of the window
     * @param cursorY design row from the top of the window
     */
    public void zoom(double delta, double cursorX, double cursorY) {
        if (box == null || !Double.isFinite(delta)) return;
        double next = Math.clamp(zoom + delta * 10, 50, 150);
        if (zoom == next) return;
        Point anchor = following() ? null : ground(cursorX, cursorY);
        zoom = next;
        if (anchor != null) {
            Point shifted = ground(cursorX, cursorY);
            pan(anchor.x() - shifted.x(), anchor.y() - shifted.y());
        }
    }

    /**
     * Move the centre within the half-open level bounds, independently of the actor.
     * @param x offset in metres east
     * @param y offset in metres north
     */
    public void pan(double x, double y) {
        if (east == 0 || north == 0 || (x == 0 && y == 0) || !Double.isFinite(x) || !Double.isFinite(y)) return;
        free = boundedPoint(centre().x() + x, centre().y() + y);
    }

    /**
     * Clamp a proposed centre to the current half-open terrain bounds.
     * @param x absolute ground coordinate in metres east
     * @param y absolute ground coordinate in metres north
     * @return valid ground point in the current terrain extent
     */
    private Point boundedPoint(double x, double y) {
        return new Point(Math.clamp(x, 0, Math.nextDown((double) east)),
                Math.clamp(y, 0, Math.nextDown((double) north)));
    }

    /**
     * Pull the ground along with the right mouse button.
     * @param dx pointer motion to the right in design units
     * @param dy pointer motion down in design units
     */
    public void drag(double dx, double dy) {
        if (box == null) return;
        double unit = scale();
        pan(-dx / unit, dy / (unit * NORTH));
    }

    /**
     * Apply the projection to the world viewport. Positive map Y runs along negative Z.
     * Only the viewport converts from top-left design units to bottom-left framebuffer space.
     * @param cam jME camera of the personal scene
     * @param pixelsX framebuffer width
     * @param pixelsY framebuffer height
     */
    public void apply(Camera cam, int pixelsX, int pixelsY) {
        if (cam.getWidth() != pixelsX || cam.getHeight() != pixelsY) cam.resize(pixelsX, pixelsY, false);
        cam.setViewPort((float) box.x() / width, (float) (box.x() + box.width()) / width,
                1 - (float) (box.y() + box.height()) / height, 1 - (float) box.y() / height);
        double unit = scale();
        float halfWidth = (float) (box.width() * .5 / unit);
        float halfHeight = (float) (box.height() * .5 / unit);
        cam.setParallelProjection(true);
        cam.setFrustum(.1f, 80, -halfWidth, halfWidth, halfHeight, -halfHeight);
        var direction = new Vector3f(0, (float) -NORTH, (float) -Math.cos(PITCH));
        var target = new Vector3f((float) centre().x(), 0, (float) -centre().y());
        cam.setLocation(target.subtractLocal(direction.mult(32)));
        cam.lookAtDirection(direction, Vector3f.UNIT_Y);
    }

    /**
     * A point in metres on the ground or in logical screen coordinates.
     * @param x horizontal coordinate
     * @param y vertical coordinate
     */
    record Point(double x, double y) {
    }

    /**
     * Playable rectangle in logical units measured from the window's top left.
     * @param x left
     * @param y top
     * @param width horizontal extent
     * @param height vertical extent
     */
    record Viewport(int x, int y, int width, int height) {
    }
}
