package org.jadv.client.model;

import javafx.geometry.Point3D;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.Box;
import javafx.scene.shape.CullFace;
import javafx.scene.shape.Cylinder;
import javafx.scene.shape.MeshView;
import javafx.scene.shape.Shape3D;
import javafx.scene.shape.Sphere;
import javafx.scene.shape.TriangleMesh;
import javafx.scene.transform.Rotate;

import java.util.HashMap;
import java.util.Map;

/** Small, locally generated solids for the miniature stage. Coordinates use JavaFX's downward Y. */
final class Shapes {
    /** Shared paints, accessed only on the JavaFX application thread. */
    private static final Map<String, PhongMaterial> PAINTS = new HashMap<>();

    /** Utility class. */
    private Shapes() {}

    /**
     * Positions a node without changing its local pivot.
     * @param node object to move
     * @param x horizontal offset
     * @param y vertical offset
     * @param z depth offset
     * @param <T> concrete node type
     * @return the moved object
     */
    private static <T extends Node> T at(T node, double x, double y, double z) {
        node.setTranslateX(x);
        node.setTranslateY(y);
        node.setTranslateZ(z);
        return node;
    }

    /**
     * Builds an articulation around a local origin.
     * @param x pivot X
     * @param y pivot Y
     * @param z pivot Z
     * @param children parts in local space
     * @return movable group
     */
    static Group group(double x, double y, double z, Node... children) {
        return at(new Group(children), x, y, z);
    }

    /**
     * Assigns a shared matte material.
     * @param part shape to paint
     * @param color web color
     * @param <T> shape type
     * @return painted shape
     */
    private static <T extends Shape3D> T paint(T part, String color) {
        part.setMaterial(PAINTS.computeIfAbsent(color, key -> {
            var material = new PhongMaterial(Color.web(key));
            material.setSpecularColor(Color.web("#101316"));
            material.setSpecularPower(14);
            return material;
        }));
        return part;
    }

    /**
     * Creates an ellipsoid.
     * @param x center X
     * @param y center Y
     * @param z center Z
     * @param rx X radius
     * @param ry Y radius
     * @param rz Z radius
     * @param color web color
     * @return painted ellipsoid
     */
    static Sphere ball(double x, double y, double z, double rx, double ry, double rz, String color) {
        var shape = new Sphere(1, 16);
        shape.setScaleX(rx);
        shape.setScaleY(ry);
        shape.setScaleZ(rz);
        return at(paint(shape, color), x, y, z);
    }

    /**
     * Creates a rectangular block.
     * @param x center X
     * @param y center Y
     * @param z center Z
     * @param w width
     * @param h height
     * @param d depth
     * @param color web color
     * @return painted block
     */
    static Box box(double x, double y, double z, double w, double h, double d, String color) {
        return at(paint(new Box(w, h, d), color), x, y, z);
    }

    /**
     * Joins two endpoints with a cylinder.
     * @param x1 start X
     * @param y1 start Y
     * @param z1 start Z
     * @param x2 end X
     * @param y2 end Y
     * @param z2 end Z
     * @param radius cross section radius
     * @param color web color
     * @return oriented rod
     */
    static Cylinder rod(double x1, double y1, double z1, double x2, double y2, double z2,
                        double radius, String color) {
        var v = new Point3D(x2 - x1, y2 - y1, z2 - z1);
        var shape = new Cylinder(radius, v.magnitude(), 12);
        if (v.getX() != 0 || v.getZ() != 0) {
            shape.getTransforms().add(new Rotate(Rotate.Y_AXIS.angle(v), Rotate.Y_AXIS.crossProduct(v)));
        }
        return at(paint(shape, color), (x1+x2)/2, (y1+y2)/2, (z1+z2)/2);
    }

    /**
     * Constructs a faceted cone.
     * @param x1 base X
     * @param y1 base Y
     * @param z1 base Z
     * @param x2 tip X
     * @param y2 tip Y
     * @param z2 tip Z
     * @param radius base radius
     * @param color web color
     * @return closed cone
     */
    static MeshView cone(double x1, double y1, double z1, double x2, double y2, double z2,
                         double radius, String color) {
        var axis = new Point3D(x2-x1, y2-y1, z2-z1).normalize();
        var u = axis.crossProduct(Math.abs(axis.getY()) < .9 ? Rotate.Y_AXIS : Rotate.X_AXIS).normalize();
        var v = axis.crossProduct(u);
        int n = 9;
        var points = new double[(n+2)*3];
        var faces = new int[n*6];
        points[0] = x2; points[1] = y2; points[2] = z2;
        points[3] = x1; points[4] = y1; points[5] = z1;
        for (int i=0; i<n; i++) {
            double a = i * 2 * Math.PI / n;
            var p = u.multiply(radius*Math.cos(a)).add(v.multiply(radius*Math.sin(a))).add(x1,y1,z1);
            int k = (i+2)*3;
            points[k] = p.getX(); points[k+1] = p.getY(); points[k+2] = p.getZ();
            int next = (i+1)%n + 2;
            int[] pair = {0, i+2, next, 1, next, i+2};
            System.arraycopy(pair, 0, faces, i*6, 6);
        }
        return mesh(color, points, faces);
    }

    /**
     * Builds a flat-shaded two-sided surface.
     * @param color web color
     * @param xyz vertex triples
     * @param triangles vertex indices in groups of three
     * @return painted mesh
     */
    static MeshView mesh(String color, double[] xyz, int... triangles) {
        var data = new TriangleMesh();
        for (double p : xyz) data.getPoints().addAll((float)p);
        data.getTexCoords().addAll(0,0);
        for (int i : triangles) data.getFaces().addAll(i,0);
        data.getFaceSmoothingGroups().setAll(new int[triangles.length/3]);
        var view = new MeshView(data);
        view.setCullFace(CullFace.NONE);
        return paint(view, color);
    }
}
