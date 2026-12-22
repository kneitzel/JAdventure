package org.jadv.client.model;

import javafx.geometry.Point3D;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.paint.Color;
import javafx.scene.paint.PhongMaterial;
import javafx.scene.shape.Shape3D;
import org.jadv.protocol.Game;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises actual JavaFX meshes and joints without launching a separate window. */
class FiguresTest {
    /** Test fixture with no mutable world state. */
    FiguresTest() {}

    /** Verifies the two hands and the weapon never become unbound while posing. */
    @Test
    @Tag("JADV-13")
    void gripsMatchAnimatedHands() {
        for (var equipped : List.of(Set.<String>of(), Set.of("shield"), Set.of("sword"),
                Set.of("sword","shield"), Set.of("greatsword"))) {
            var figure = Figures.human("Robin",equipped);
            var hands = figure.node().lookupAll("#glove");
            assertEquals(2,hands.size());
            var main = hands.stream().min(java.util.Comparator.comparingDouble(n -> n.localToScene(Point3D.ZERO).getX()))
                    .orElseThrow();
            var idle = main.localToScene(Point3D.ZERO);
            figure.pose("attack",.68);
            var attack = main.localToScene(Point3D.ZERO);
            assertTrue(idle.distance(attack) > 10);
            figure.pose("block",.6);
            var block = main.localToScene(Point3D.ZERO);
            assertTrue(attack.distance(block) > 10);
            for (String action : List.of("idle","walk","run","attack","block")) {
                for (double t : List.of(0.0,.37,.73,1.19)) {
                    figure.pose(action,t);
                    for (String id : equipped) {
                        Node gear = figure.node().lookup("#"+id);
                        var model = Asset.item(id);
                        for (String socket : model.anchors().keySet()) {
                            var grip = gear.localToScene(model.point(socket));
                            assertTrue(hands.stream().anyMatch(hand ->
                                    hand.localToScene(Point3D.ZERO).distance(grip)<.001),id+" "+action);
                        }
                    }
                }
            }
        }
    }

    /** Ensures a local chest recolor is scoped to the torso and a missing texture retains that dye.
     * @param directory isolated replacement assets
     * @throws IOException if the local test file cannot be created
     */
    @Test
    @Tag("JADV-18")
    @Tag("JADV-19")
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void overrideOneGarment(@TempDir Path directory) throws IOException {
        var before = Figures.human("Robin",Set.of("legs","sword"));
        var chest = Asset.load("clothing/ranger/chest");
        Path file = directory.resolve("clothing/ranger/chest.json");
        Files.createDirectories(file.getParent());
        var changed = Game.JSON.valueToTree(chest);
        ((com.fasterxml.jackson.databind.node.ObjectNode)changed.path("colors")).put("primary","#cc00bb");
        ((com.fasterxml.jackson.databind.node.ObjectNode)changed).put("texture","missing.png");
        Game.JSON.writeValue(file.toFile(),changed);
        String old = System.setProperty("jadv.models",directory.toString());
        try {
            var after = Figures.human("Robin",Set.of("legs","sword"));
            assertNotEquals(paint(before,"torso",1),paint(after,"torso",1));
            assertEquals(Color.web("#cc00bb"),paint(after,"torso",1));
            for (String key : List.of("cap","shoulder","glove","bracer","shin","shoe","sword")) {
                assertEquals(paint(before,key,0),paint(after,key,0),key);
            }
            var texture = new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB);
            texture.setRGB(1,1,0x3377dd);
            javax.imageio.ImageIO.write(texture,"png",directory.resolve("fabric.png").toFile());
            ((com.fasterxml.jackson.databind.node.ObjectNode)changed).put("texture","fabric.png");
            Game.JSON.writeValue(file.toFile(),changed);
            var dyed = Figures.human("Robin",Set.of("legs","sword"));
            var torso = (Group) dyed.node().lookup("#torso");
            var fabric = (PhongMaterial) ((Shape3D)torso.getChildren().get(1)).getMaterial();
            assertEquals(0xff3377dd,fabric.getDiffuseMap().getPixelReader().getArgb(1,1));
            assertEquals(Color.web("#cc00bb"),fabric.getDiffuseColor());
            var armored = Figures.human("Robin",Set.of("legs","chest","sword"));
            assertNotEquals(paint(after,"torso",1),paint(armored,"torso",1));
            assertEquals(paint(after,"cap",0),paint(armored,"cap",0));
            assertEquals(paint(after,"shoe",0),paint(armored,"shoe",0));
        } finally {
            if (old == null) System.clearProperty("jadv.models");
            else System.setProperty("jadv.models",old);
        }
    }

    /**
     * Finds the actual diffuse paint on the requested part.
     * @param figure rendered model
     * @param group name of the anchored part
     * @param index solid within that part
     * @return resolved display color
     */
    private static Color paint(Figures figure,String group,int index) {
        Group g = (Group) figure.node().lookup("#"+group);
        Shape3D node = (Shape3D) g.getChildren().get(index);
        return ((PhongMaterial)node.getMaterial()).getDiffuseColor();
    }

    /** Exercises all 21 garments and five loose models from the distributed bundle. */
    @Test
    @Tag("JADV-18")
    @Tag("JADV-19")
    void groundAndClothingResourcesFit() {
        var human = Asset.load("rigs/human");
        var slots = Set.of("head","shoulders","arms","hands","chest","legs","shoes");
        for (String profile : List.of("Mira","Robin")) assertEquals(slots,human.outfits().get(profile).keySet());
        for (String slot : slots) {
            Set<String> joints = Asset.load("clothing/base/"+slot).groups().keySet();
            for (String style : List.of("base","ranger","knight")) {
                var asset = Asset.load("clothing/"+style+"/"+slot);
                assertEquals(joints,asset.groups().keySet());
                for (String joint : joints) assertFalse(asset.build(joint).getChildren().isEmpty());
            }
        }
        assertEquals(5,Game.ITEM_TYPES.size());
        for (String id : Game.ITEM_TYPES.keySet()) {
            var box = Figures.item(id).getBoundsInLocal();
            assertEquals(76,box.getHeight(),.01);
            assertEquals(0,box.getMaxY(),.01);
            assertEquals(0,box.getCenterX(),.01);
            assertEquals(0,box.getCenterZ(),.01);
        }
    }

    /** Checks flight, touchdown, separate strides and temporary flame geometry. */
    @Test
    @Tag("JADV-11")
    void dragonMovesAndLands() {
        var dragon = Figures.dragon();
        var body = dragon.node().lookup("#body");
        dragon.pose("walk",.4);
        var walk = body.localToScene(Point3D.ZERO);
        dragon.pose("run",.4);
        var run = body.localToScene(Point3D.ZERO);
        assertTrue(walk.distance(run)>1);
        dragon.pose("fly",1);
        assertTrue(body.localToScene(Point3D.ZERO).getY() < -50);
        dragon.pose("walk",.5);
        assertTrue(body.localToScene(Point3D.ZERO).getY() > -5);
        var bounds = dragon.node().getBoundsInLocal();
        dragon.pose("fire",1.3);
        assertTrue(dragon.node().getBoundsInLocal().getMinZ() < bounds.getMinZ()-100);
        dragon.pose("fire",2.9);
        assertTrue(dragon.node().getBoundsInLocal().getMinZ() > bounds.getMinZ()-20);
    }
}
