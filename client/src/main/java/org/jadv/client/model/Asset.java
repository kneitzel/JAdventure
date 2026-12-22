package org.jadv.client.model;

import javafx.geometry.Point3D;
import javafx.scene.Group;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.Shape3D;
import org.jadv.protocol.Game;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Local art definition. A rig specifies its motions and anchors, while clothing and
 * hand-held items supply geometry in the local coordinates of each attached joint.
 * @param colors named dye and trim colors
 * @param texture optional image relative to the model directory, applied to primary fabric
 * @param groups primitive geometry by attachment point
 * @param anchors sockets and joint origins
 * @param motions supported movement and gesture names
 * @param outfits profile-to-slot selections for base clothing
 * @param garment reference to the common clothing asset for a wearable item
 */
record Asset(Map<String,String> colors, String texture, Map<String,List<Solid>> groups,
             Map<String,Socket> anchors, List<String> motions, Map<String,Map<String,String>> outfits,
             String garment) {
    /**
     * A joint in local model space.
     * @param x horizontal offset
     * @param y downward offset
     * @param z depth
     */
    record Socket(double x, double y, double z) {}

    /**
     * One solid or mesh with an explicit paint reference.
     * @param shape primitive type
     * @param paint named color or literal hexadecimal value
     * @param points coordinates and dimensions in model space
     * @param triangles triples of vertex indices for mesh surfaces
     */
    record Solid(String shape, String paint, double[] points, int[] triangles) {
        /**
         * Constructs a fresh JavaFX node. The same geometry can be worn and shown on the ground.
         * @param color resolved diffuse color
         * @return new solid
         */
        Shape3D build(String color) {
            double[] p = points;
            return switch (shape) {
                case "ball" -> Shapes.ball(p[0],p[1],p[2],p[3],p[4],p[5],color);
                case "box" -> Shapes.box(p[0],p[1],p[2],p[3],p[4],p[5],color);
                case "cone" -> Shapes.cone(p[0],p[1],p[2],p[3],p[4],p[5],p[6],color);
                case "rod" -> Shapes.rod(p[0],p[1],p[2],p[3],p[4],p[5],p[6],color);
                case "mesh" -> Shapes.mesh(color,p,triangles);
                default -> throw new IllegalArgumentException("Unbekannte Form: " + shape);
            };
        }
    }

    /**
     * Opens a local override or a bundled resource. No server-controlled URLs are resolved.
     * @param relative file relative to the art root
     * @return local stream or null for a missing asset
     * @throws IOException if a local override cannot be opened
     */
    private static InputStream open(String relative) throws IOException {
        if (!relative.matches("[a-zA-Z0-9_./-]+") || relative.contains("..") || relative.startsWith("/")) {
            throw new IllegalArgumentException("Ungültiger Modellpfad: " + relative);
        }
        String directory = System.getProperty("jadv.models");
        if (directory != null) {
            Path file = Path.of(directory).resolve(relative);
            if (Files.isRegularFile(file)) return Files.newInputStream(file);
        }
        return Asset.class.getResourceAsStream("/models/" + relative);
    }

    /**
     * Reads one definition anew at model construction time.
     * @param path logical asset path without extension
     * @return loaded definition
     * @throws IllegalStateException for an unreadable or missing definition
     */
    static Asset load(String path) {
        try (var in = open(path + ".json")) {
            if (in == null) throw new IOException("Datei fehlt");
            return Game.JSON.readValue(in,Asset.class);
        } catch (IOException e) {
            throw new IllegalStateException("Fehler beim Laden von " + path,e);
        }
    }

    /**
     * Loads the local model selected by an item type.
     * @param id catalog model key
     * @return appearance including the garment shared by dropped and worn armor
     */
    static Asset item(String id) {
        var definition = load("items/" + id);
        return definition.garment == null ? definition : load(definition.garment);
    }

    /**
     * Resolves one socket.
     * @param name socket key
     * @return coordinates relative to the parent
     */
    Point3D point(String name) {
        Socket socket = Objects.requireNonNull(anchors.get(name),name);
        return new Point3D(socket.x,socket.y,socket.z);
    }

    /**
     * Produces a separate textured paint so a fabric change cannot affect other slots.
     * @return paint, or null to retain the chosen flat color
     */
    private PhongMaterial fabric() {
        if (texture == null || texture.isBlank()) return null;
        try (var in = open(texture)) {
            if (in == null) return null;
            var image = new Image(in);
            if (image.isError()) return null;
            var paint = new PhongMaterial(Color.web(colors.get("primary")));
            paint.setDiffuseMap(image);
            return paint;
        } catch (IOException ignored) {
            return null;
        }
    }

    /**
     * Instantiates all pieces belonging to one animated joint.
     * @param name group key
     * @return independent geometry in the coordinate system of its attachment point
     */
    Group build(String name) {
        Group group = new Group();
        group.setId(name);
        var material = fabric();
        for (Solid piece : Objects.requireNonNull(groups.get(name),name)) {
            var node = piece.build(colors.getOrDefault(piece.paint,piece.paint));
            if (material != null && piece.paint.equals("primary")) node.setMaterial(material);
            group.getChildren().add(node);
        }
        return group;
    }
}
