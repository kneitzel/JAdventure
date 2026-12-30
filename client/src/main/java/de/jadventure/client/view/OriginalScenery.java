package de.jadventure.client.view;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.FastMath;
import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.VertexBuffer;

import java.util.ArrayList;
import java.util.List;

/**
 * Construct well, settlement and nature meshes from the original scenery shapes.
 *
 * <p>Use {@link #create(AssetManager, String)} with a known scenery key to build
 * a separate lit mesh. {@link CourtyardScene} places the resulting geometry
 * in the released personal view. This renderer owns shape and color only.</p>
 */
final class OriginalScenery {
    /** Consecutive triangle vertices. */
    private final List<Float> positions = new ArrayList<>();
    /** RGBA colour per vertex. */
    private final List<Float> colors = new ArrayList<>();

    /** Start an empty mesh. */
    private OriginalScenery() { }

    /**
     * Build the original visual at the local placement origin.
     * @param assets local material loader
     * @param name approved scenery key
     * @return detached geometry
     */
    static Geometry create(AssetManager assets, String name) {
        var builder = new OriginalScenery();
        builder.scenery(0, 0, name);
        var mesh = new Mesh();
        mesh.setBuffer(VertexBuffer.Type.Position, 3, floats(builder.positions));
        mesh.setBuffer(VertexBuffer.Type.Color, 4, floats(builder.colors));
        mesh.updateBound();
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setBoolean("VertexColor", true);
        material.getAdditionalRenderState().setFaceCullMode(RenderState.FaceCullMode.Off);
        var result = new Geometry(name, mesh);
        result.setMaterial(material);
        return result;
    }

    /**
     * Copy triangle attributes into one contiguous vertex buffer.
     * @param values boxed coordinates or colours
     * @return primitive array for the engine mesh
     */
    private static float[] floats(List<Float> values) {
        var buffer = new float[values.size()];
        for (int i = 0; i < buffer.length; i++) {
            buffer[i] = values.get(i);
        }
        return buffer;
    }

    /**
     * Add one shaded triangle to the mesh.
     * @param rgb original colour
     * @param shade original light multiplier
     * @param corners successive triangle vertices
     */
    private void face(int rgb, float shade, Vector3f... corners) {
        for (var corner : corners) {
            positions.add(corner.x);
            positions.add(corner.y);
            positions.add(corner.z);
            colors.add(Math.min(1, (rgb >> 16 & 255) * shade / 255));
            colors.add(Math.min(1, (rgb >> 8 & 255) * shade / 255));
            colors.add(Math.min(1, (rgb & 255) * shade / 255));
            colors.add(1f);
        }
    }

    /** Draw one original landscape model at the centre of its authorised marker.
     * @param x east coordinate
     * @param z negative north coordinate
     * @param scenery released shape */
    private void scenery(float x, float z, String scenery) {
        switch (scenery) {
            case "humanwell" -> {
                for (int i = 0; i < 10; i++) {
                    float angle = FastMath.TWO_PI * i / 10;
                    column(x + .42f * FastMath.cos(angle), z + .42f * FastMath.sin(angle),
                            0, .48f, .15f, .14f, i % 2 == 0 ? 0x929696 : 0x757f81);
                }
                column(x, z, .18f, .22f, .34f, .34f, 0x4998a4);
                block(x - .42f, z, .42f, 1.38f, .042f, .055f, 0x553928);
                block(x + .42f, z, .42f, 1.38f, .042f, .055f, 0x553928);
                roof(x, z, 1.22f, 1.64f, .65f, .43f, 0x9a4c39);
            }
            case "timberhouse" -> {
                block(x, z, 0, .27f, 1.04f, .92f, 0x777e70);
                block(x, z, .27f, 1.88f, 1.04f, .92f, 0xe9d8b5);
                for (int post = -2; post <= 2; post++) {
                    block(x + post * .49f, z + .928f, .27f, 1.9f, .045f, .024f, 0x624434);
                    block(x + post * .49f, z - .928f, .27f, 1.9f, .045f, .024f, 0x624434);
                }
                block(x, z, 1.7f, 1.82f, 1.06f, .95f, 0x624434);
                block(x, z, .27f, 1.34f, .23f, .953f, 0x49332b);
                roof(x, z, 1.88f, 2.71f, 1.18f, 1.02f, 0xa1513f);
            }
            case "orcfire" -> {
                for (int i = 0; i < 7; i++) {
                    float angle = FastMath.TWO_PI * i / 7;
                    column(x + .41f * FastMath.cos(angle), z + .41f * FastMath.sin(angle),
                            0, .17f, .13f, .085f, 0x726053);
                }
                column(x, z, .07f, .72f, .27f, 0, 0xe75723);
                column(x - .13f, z + .08f, .1f, .41f, .17f, 0, 0xffc15d);
                column(x + .14f, z - .06f, .08f, .48f, .16f, 0, 0xff993b);
            }
            case "orcpalisade" -> {
                for (int log = -1; log <= 1; log++) {
                    float cap = log == 0 ? 1.7f : 1.48f;
                    float centre = x + log * .29f;
                    column(centre, z, 0, cap, .15f, .14f, 0x745039);
                    column(centre, z, cap, cap + .29f, .14f, 0, 0xaf8353);
                }
                block(x, z + .13f, .69f, .79f, .43f, .055f, 0x48392b);
            }
            case "orchut" -> {
                column(x, z, 0, .42f, 1.17f, 1.13f, 0x695a4c);
                column(x, z, .42f, 1.39f, 1.13f, .98f, 0xa57952);
                column(x, z, 1.37f, 2.16f, 1.28f, .11f, 0x714431);
                block(x, z + .88f, .15f, 1.2f, .34f, .18f, 0x3c2b21);
                block(x - .39f, z + .96f, .14f, 1.26f, .065f, .085f, 0x523b2b);
                block(x + .39f, z + .96f, .14f, 1.26f, .065f, .085f, 0x523b2b);
            }
            case "tree" -> {
                column(x, z, 0, 1.52f, .12f, .075f, 0x674737);
                column(x, z, 1.19f, 2.1f, .47f, .64f, 0x3d704d);
                column(x, z, 2.1f, 2.91f, .64f, .07f, 0x5f9050);
            }
            case "boulder" -> {
                column(x, z, 0, .54f, .53f, .47f, 0x706963);
                column(x, z, .54f, .88f, .47f, .16f, 0x9d8d79);
            }
        }
    }

    /** Draw an axis-aligned solid with simple directional shading.
     * @param x east coordinate
     * @param z negative north coordinate
     * @param low base height
     * @param high top height
     * @param width half extent east and west
     * @param depth half extent north and south
     * @param rgb material colour */
    private void block(float x, float z, float low, float high, float width, float depth, int rgb) {
        var a = new Vector3f(x - width, low, z - depth);
        var b = new Vector3f(x + width, low, z - depth);
        var c = new Vector3f(x + width, low, z + depth);
        var d = new Vector3f(x - width, low, z + depth);
        var lift = new Vector3f(0, high - low, 0);
        var e = a.add(lift);
        var f = b.add(lift);
        var g = c.add(lift);
        var h = d.add(lift);
        quad(rgb, .72f, a, b, f, e);
        quad(rgb, .84f, b, c, g, f);
        quad(rgb, 1, c, d, h, g);
        quad(rgb, .93f, d, a, e, h);
        quad(rgb, 1.04f, h, e, f, g);
    }

    /** Draw a gable with an east-west ridge.
     * @param x east coordinate
     * @param z negative north coordinate
     * @param eave height at the edges
     * @param ridge upper height
     * @param width half extent east and west
     * @param depth half extent north and south
     * @param rgb material colour */
    private void roof(float x, float z, float eave, float ridge, float width, float depth, int rgb) {
        var a = new Vector3f(x - width, eave, z - depth);
        var b = new Vector3f(x + width, eave, z - depth);
        var c = new Vector3f(x + width, eave, z + depth);
        var d = new Vector3f(x - width, eave, z + depth);
        var west = new Vector3f(x - width, ridge, z);
        var east = new Vector3f(x + width, ridge, z);
        quad(rgb, .83f, a, b, east, west);
        quad(rgb, 1, east, c, d, west);
        face(rgb, .68f, c, east, b);
        face(rgb, .79f, a, west, d);
    }

    /**
     * Triangulate one shaded surface with a shared material colour.
     * @param rgb material colour
     * @param light shade factor
     * @param a first corner
     * @param b second corner
     * @param c third corner
     * @param d fourth corner
     */
    private void quad(int rgb, float light, Vector3f a, Vector3f b, Vector3f c, Vector3f d) {
        face(rgb, light, a, b, c);
        face(rgb, light, a, c, d);
    }

    /**
     * Add a tapered octagon for trees, stonework or decorative height. Stay inside the released tile.
     * @param x east coordinate
     * @param z negative north coordinate
     * @param base lower elevation
     * @param top upper elevation
     * @param radius lower radius
     * @param tip upper radius, or zero for a point
     * @param rgb already shaded for memory
     */
    private void column(float x, float z, float base, float top, float radius, float tip, int rgb) {
        var centre = new Vector3f(x, top, z);
        var lower = new Vector3f(x + radius, base, z);
        var upper = new Vector3f(x + tip, top, z);
        for (int i = 1; i <= 8; i++) {
            float angle = FastMath.TWO_PI * i / 8;
            float dx = FastMath.cos(angle), dz = FastMath.sin(angle);
            var next = new Vector3f(x + radius * dx, base, z + radius * dz);
            var edge = new Vector3f(x + tip * dx, top, z + tip * dz);
            float light = .81f - .23f * dx;
            face(rgb, light, lower, next, upper);
            if (tip > 0) {
                face(rgb, light, upper, next, edge);
                face(rgb, 1, centre, upper, edge);
            }
            lower = next;
            upper = edge;
        }
    }

}
