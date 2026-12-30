package de.jadventure.client;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Build and animate the miniature windmill scene used in the launcher.
 *
 * <p>Create it with the menu's root and asset manager, frame it with the supplied
 * camera bounds, and call {@link #update(float)} with elapsed frame seconds.
 * For a played meadow, use {@link LocalMeadowScene} and its server-confirmed frames.</p>
 */
public final class MeadowScene {
    /** Rotating part, separate from the single static mesh. */
    private final Geometry sails;

    /** Build the two meshes once from original primitives.
     * @param root scene root
     * @param assets material loader
     */
    public MeadowScene(Node root, AssetManager assets) {
        var land = new Shapes();
        land.valley();
        land.mill();
        root.attachChild(land.build(assets, "Drachenwiese"));
        var rotor = new Shapes();
        for (int i = 0; i < 4; i++) {
            double angle = i * Math.PI / 2;
            rotor.blade(angle, .05f, 1.94f, -.04f, .04f, 0x59362b);
            rotor.blade(angle, .56f, 1.90f, .04f, .38f, 0xffe6aa);
            rotor.blade(angle, .56f, 1.90f, .36f, .39f, 0xb77643);
            for (float r = .55f; r < 2; r += .27f) rotor.blade(angle, r, r + .02f, .04f, .36f, 0xa2643c);
        }
        rotor.box(0, -.13f, .05f, .26f, .26f, .1f, 0xd07837);
        sails = rotor.build(assets, "Windrad");
        sails.setLocalTranslation(3.2f, 3.64f, 1.18f);
        sails.rotate(0, 0, .56f);
        root.attachChild(sails);
    }

    /** Set the fixed view of the miniature independently of UI resolution.
     * @param camera menu camera
     * @param left normalised left edge
     * @param right normalised right edge
     * @param bottom normalised lower edge
     * @param top normalised upper edge
     */
    public static void frame(Camera camera, float left, float right, float bottom, float top) {
        camera.setViewPort(left, right, bottom, top);
        camera.setLocation(new Vector3f(0, 7, 18));
        camera.lookAt(new Vector3f(0, 1.9f, 0), Vector3f.UNIT_Y);
        camera.setParallelProjection(true);
        float half = 4.35f * camera.getWidth() * (right - left) / (camera.getHeight() * (top - bottom));
        camera.setFrustum(.1f, 80, -half, half, 4.35f, -4.35f);
    }

    /** Advance the rotor at a constant angular speed.
     * @param seconds frame duration
     */
    public void update(float seconds) {
        sails.rotate(0, 0, -seconds * .28f);
    }

    /** Flat coloured triangles with baked directional shading. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Shapes {
        /** Triangle corners in scene coordinates. */
        private final List<Vector3f> points = new ArrayList<>();
        /** Corresponding colours. */
        private final List<ColorRGBA> colours = new ArrayList<>();
        /** Repeatable scenery placements. */
        private final Random random = new Random(207);

        /** Add a corner.
         * @param point position
         * @param rgb base colour
         * @param light brightness
         */
        private void vertex(Vector3f point, int rgb, float light) {
            points.add(point);
            colours.add(new ColorRGBA((rgb >> 16) * light / 255, ((rgb >> 8) & 255) * light / 255,
                    (rgb & 255) * light / 255, 1));
        }

        /** Append a flat face in perimeter order.
         * @param rgb base colour
         * @param light brightness
         * @param corners triangle or convex polygon
         */
        private void face(int rgb, float light, Vector3f... corners) {
            for (int i = 2; i < corners.length; i++) {
                vertex(corners[0], rgb, light);
                vertex(corners[i - 1], rgb, light);
                vertex(corners[i], rgb, light);
            }
        }

        /** Convert the collected triangles to a single draw.
         * @param assets material loader
         * @param name scene label
         * @return renderable geometry
         */
        Geometry build(AssetManager assets, String name) {
            var mesh = new Mesh();
            mesh.setBuffer(VertexBuffer.Type.Position, 3, BufferUtils.createFloatBuffer(points.toArray(Vector3f[]::new)));
            mesh.setBuffer(VertexBuffer.Type.Color, 4, BufferUtils.createFloatBuffer(colours.toArray(ColorRGBA[]::new)));
            mesh.updateBound();
            var shape = new Geometry(name, mesh);
            var paint = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
            paint.setBoolean("VertexColor", true);
            paint.getAdditionalRenderState().setFaceCullMode(RenderState.FaceCullMode.Off);
            shape.setMaterial(paint);
            return shape;
        }

        /** Make a point on a horizontal ring.
         * @param base centre
         * @param radius distance from the axis
         * @param angle azimuth
         * @return ring point
         */
        private Vector3f ring(Vector3f base, float radius, float angle) {
            return base.add(radius * FastMath.cos(angle), 0, radius * FastMath.sin(angle));
        }

        /** Draw a tapered tower, tree crown or hill.
         * @param x east
         * @param y base height
         * @param z depth
         * @param low base radius
         * @param high top radius
         * @param height vertical extent
         * @param rgb colour
         */
        private void tower(float x, float y, float z, float low, float high, float height, int rgb) {
            var base = new Vector3f(x, y, z);
            var top = base.add(0, height, 0);
            for (int i = 0; i < 10; i++) {
                float a = FastMath.TWO_PI * i / 10;
                float b = FastMath.TWO_PI * (i + 1) / 10;
                var first = ring(top, high, a);
                var second = ring(top, high, b);
                face(rgb, .86f + .17f * FastMath.sin(a + 1.05f),
                        ring(base, low, a), ring(base, low, b), second, first);
                if (high > 0) face(rgb, 1, top, first, second);
            }
        }

        /** Front, roof and sides of an axis-aligned detail.
         * @param x centre x
         * @param y bottom
         * @param z centre z
         * @param w width
         * @param h height
         * @param d depth
         * @param rgb colour
         */
        void box(float x, float y, float z, float w, float h, float d, int rgb) {
            var a = new Vector3f(x - w / 2, y, z + d / 2);
            var b = a.add(w, 0, 0);
            var c = b.add(0, 0, -d);
            var e = a.add(0, 0, -d);
            face(rgb, .9f, a, b, b.add(0,h,0), a.add(0,h,0));
            face(rgb, 1, a.add(0,h,0), b.add(0,h,0), c.add(0,h,0), e.add(0,h,0));
            face(rgb, .75f, a, e, e.add(0,h,0), a.add(0,h,0));
            face(rgb, .7f, b, c, c.add(0,h,0), b.add(0,h,0));
        }

        /** Draw a rectangular strip in the rotor plane.
         * @param angle azimuth
         * @param from inner radius
         * @param to outer radius
         * @param low first edge
         * @param high second edge
         * @param rgb colour
         */
        void blade(double angle, float from, float to, float low, float high, int rgb) {
            float x = (float) Math.cos(angle), y = (float) Math.sin(angle);
            float z = high - low < .1f || to - from < .1f ? .025f : 0;
            face(rgb, 1, new Vector3f(from*x-low*y, from*y+low*x, z),
                    new Vector3f(to*x-low*y, to*y+low*x, z),
                    new Vector3f(to*x-high*y, to*y+high*x, z),
                    new Vector3f(from*x-high*y, from*y+high*x, z));
        }

        /** Stone mill with timber bands and a tiled cap. */
        void mill() {
            tower(3.2f, -.06f, 0, 1.05f, .73f, 3.98f, 0xffe0aa);
            tower(3.2f, 0, 0, 1.11f, 1.07f, .36f, 0x907461);
            tower(3.2f, 2.15f, 0, .93f, .93f, .11f, 0x93492e);
            tower(3.2f, 3.8f, 0, 1, 1, .18f, 0x5b3931);
            tower(3.2f, 3.97f, 0, 1.16f, .08f, 1.12f, 0xd55636);
            tower(3.2f, 5.08f, 0, .1f, .06f, .32f, 0xf6c161);
            box(3.2f, 0, 1, .54f, 1.12f, .18f, 0x50322c);
            box(3.2f, 0, 1.1f, .37f, 1.02f, .04f, 0xa14f30);
            box(3.2f, 1.12f, 1.06f, .76f, .1f, .38f, 0x733d31);
            box(3.2f, 3.54f, .91f, .22f, .2f, .56f, 0x573a30);
            for (int i : new int[]{-1, 1}) {
                box(3.2f + i * .41f, 2.59f, .72f, .23f, .45f, .09f, 0x50312c);
                box(3.2f + i * .41f, 2.65f, .78f, .13f, .32f, .02f, 0xffbd4a);
            }
        }

        /** Build distant ridges, rolling fields, a winding path and flowers. */
        void valley() {
            for (int i = 0; i < 2; i++) {
                for (int x = -24; x < 26; x += 3) {
                    float y = random.nextFloat() * 1.8f;
                    tower(x, -4, -12 + 5 * i, 6, 0, 5 + y, i == 0 ? 0x91b3c2 : 0x5a918e);
                }
            }
            for (int i = 0; i < 130; i++) {
                float x = random.nextFloat() * 32 - 16;
                float z = random.nextFloat() * 16 - 6;
                if (z > -2 && x > -.1f && x < 5.9f) continue;
                float h = (z < -2 ? .6f : 1.25f) + random.nextFloat() * 1.7f;
                box(x, -.1f, z, .13f, .45f, .13f, 0x623627);
                int tone = z < -2 ? 0x428075 : 0x145e53;
                tower(x, .25f, z, h * .33f, 0, h * .78f, tone);
                tower(x, .25f + h * .32f, z, h * .26f, 0, h * .69f, tone + 0x0b1911);
            }
            for (int z = -8; z < 17; z++) {
                for (int x = -24; x < 24; x++) {
                    int grass = z < 0 ? 0x8db458 : z < 6 ? 0x9abd55 : 0x64954e;
                    var a = new Vector3f(x, 0, z);
                    var b = a.add(1, 0, 1);
                    face(grass, .92f + random.nextFloat() * .1f, a, a.add(1,0,0), b);
                    face(grass, .92f + random.nextFloat() * .1f, a, a.add(0,0,1), b);
                }
            }
            for (int i = 0; i < 40; i++) {
                float z = i * .4f;
                face(0xe4b96c, 1, edge(z,-1), edge(z,1), edge(z+.4f,1), edge(z+.4f,-1));
                if (i % 3 == 0) {
                    var p = edge(z, 1);
                    box(p.x + .28f, 0, z, .13f, .48f, .14f, 0xa96736);
                }
            }
            for (int i = 0; i < 650; i++) {
                float x = random.nextFloat() * 15 - 5;
                float z = random.nextFloat() * 13 - 1;
                if (x > edge(z,-1).x && x < edge(z,1).x) continue;
                tower(x, 0, z, .08f, 0, .12f + random.nextFloat() * .18f, 0x669544);
                if (i % 3 == 0) box(x, .14f, z, .075f, .075f, .075f, i % 2 == 0 ? 0xffde68 : 0xfff1d4);
            }
        }

        /** Evaluate one border of the path to the mill.
         * @param z distance toward the camera
         * @param side left or right
         * @return point above the grass
         */
        private Vector3f edge(float z, int side) {
            return new Vector3f(3.2f + .85f * FastMath.sin(z * .7f) + side * (.4f + .041f * z), .012f, z);
        }
    }
}
