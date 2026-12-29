package org.jadv.client.render.scene;

import com.google.protobuf.ByteString;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.bounding.BoundingBox;
import com.jme3.scene.Node;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.exploration.DoorClicks;
import org.jadv.client.exploration.ExploreMap;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Behaviour of the real wall model scene independent of native frame scheduling. */
@Tag("JADV-164")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
public final class WallSceneTest {
    /** One cell corridor facing the original fixed-pitch north-up camera. */
    private static final Point PLAYER = new Point(5.5,4.65);
    /** Across the view ray of the player. */
    private static final FieldEdge FRONT = new FieldEdge("front",5,4,0,"straight-wall",true,true);
    /** Same piece farther north, where it cannot hide the controlled character. */
    private static final FieldEdge BACK = new FieldEdge("back",5,6,0,"straight-wall",true,true);
    /** Decoration on the foreground wall. */
    private static final FieldEdge BANNER = new FieldEdge("banner",5,4,0,"banner",false,false);
    /** Stable orientation of the door mount with both sides visible in this local frame. */
    private static final FieldEdge CLOSED = new FieldEdge("entry",7,8,0,"door",true,true);
    /** Identical door with a fresh visible open state. */
    private static final FieldEdge OPEN = new FieldEdge("entry",7,8,0,"door",false,false);

    /**
     * @param edges actual authorised placement list
     * @return bounded local courtyard
     */
    public static Patch courtyard(List<FieldEdge> edges) {
        String row = "F".repeat(16) + "?".repeat(Patch.SIDE-16);
        return new Patch(0,0,row.repeat(16)+"?".repeat(Patch.SIDE*(Patch.SIDE-16)),
                ByteString.EMPTY,16,16,edges);
    }

    /**
     * @param rig prepared camera
     * @param patch observed courtyard
     * @param player own world position
     */
    private static void look(CameraRig rig,Patch patch,Point player) {
        rig.accept(new Actor("Asta",player.x(),player.y(),0,"idle",0,Set.of(),null),patch);
    }

    /** Short geometry, ordinary wall, rescaled projection and full authority use the same release. */
    @Test void clippedVisualOnly() {
        var scene = new WallScene(new DesktopAssetManager(true));
        var stage = new Node();
        var camera = new CameraRig();
        camera.layout(900,600,new Tools.Box(0,42,900,558));
        var patch = courtyard(List.of(FRONT,BACK,BANNER));
        look(camera,patch,PLAYER);
        scene.show(stage,patch,camera,PLAYER,Map.of());
        stage.updateGeometricState();
        var shortWall = (Node)stage.getChild("wall:front");
        var tallWall = (Node)stage.getChild("wall:back");
        assertNotNull(shortWall.getChild("Gekürzt"));
        assertNotNull(tallWall.getChild("Voll"));
        assertNotNull(((Node)stage.getChild("wall:banner")).getChild("Gekürzt"));
        var shortBound = (BoundingBox)shortWall.getWorldBound();
        assertTrue(shortBound.getCenter().y+shortBound.getYExtent() < .19,shortBound::toString);
        var tallBound = (BoundingBox)tallWall.getWorldBound();
        assertTrue(tallBound.getCenter().y+tallBound.getYExtent() > 2.2);
        var between = new Point(5.5,5.25);
        var pixel = camera.screen(between.x(),between.y(),0);
        assertEquals(between.x(),camera.ground(pixel.x(),pixel.y()).x(),1e-8);
        assertEquals(between.y(),camera.ground(pixel.x(),pixel.y()).y(),1e-8);
        assertTrue(patch.released(Map.of()).edgeBarrier(PLAYER,new Point(5.5,3.55),Game.PLAYER_RADIUS,false));
        assertTrue(patch.released(Map.of()).edgeBarrier(PLAYER,new Point(5.5,3.55),0,true));
        assertFalse(patch.released(Map.of()).edgeBarrier(PLAYER,between,Game.PLAYER_RADIUS,false));

        camera.pan(2,2);
        camera.layout(1050,640,new Tools.Box(170,42,760,598));
        scene.show(stage,patch,camera,PLAYER,Map.of());
        assertNotNull(shortWall.getChild("Gekürzt"));
        camera.pan(8,5);
        scene.show(stage,patch,camera,PLAYER,Map.of());
        assertNotNull(shortWall.getChild("Voll"));
        scene.show(stage,courtyard(List.of()),camera,PLAYER,Map.of());
        assertNull(stage.getChild("Wandbauteile"));
    }

    /** An open leaf rotates about its actual hinge while the grant can remove its scene node. */
    @Test void doorStateAndWithdrawal() {
        var scene = new WallScene(new DesktopAssetManager(true));
        var stage = new Node();
        var camera = new CameraRig();
        camera.layout(950,620,new Tools.Box(0,42,950,578));
        Point player = new Point(7.5,7.3);
        var closed = courtyard(List.of(CLOSED));
        look(camera,closed,player);
        scene.show(stage,closed,camera,player,Map.of());
        stage.updateGeometricState();
        var standing = stage.getChild("wall:entry");
        var width = ((BoundingBox)standing.getWorldBound()).getXExtent();

        var open = courtyard(List.of(OPEN));
        scene.show(stage,open,camera,player,Map.of());
        stage.updateGeometricState();
        var swung = (Node)stage.getChild("wall:entry");
        assertNotSame(standing,swung);
        var openBound = (BoundingBox)swung.getWorldBound();
        assertTrue(openBound.getXExtent() < width*.3);
        assertTrue(openBound.getZExtent() > width*.9);
        assertNotNull(swung.getChild("Scharnier"));
        assertTrue(closed.released(Map.of()).edgeBarrier(player,new Point(7.5,8.5),0,false));
        assertFalse(open.released(Map.of()).edgeBarrier(player,new Point(7.5,8.5),0,false));
        scene.clear();
        assertNull(stage.getChild("wall:entry"));
    }

    /** The exploration tool uses current edges even when the 3D geometry is shortened. */
    @Test void chartUsesMapEdges() {
        var canvas = new BufferedImage(256,256,BufferedImage.TYPE_INT_RGB);
        var output = canvas.createGraphics();
        try {
            var patch = courtyard(List.of(FRONT));
            ExploreMap.draw(output,new Tools.Box(0,0,256,256),patch,new Point(7,7),new Point(8,8),Map.of(),null);
            assertEquals(0x362920,canvas.getRGB(118,144)&0xffffff);
            ExploreMap.draw(output,new Tools.Box(0,0,256,256),courtyard(List.of()),new Point(7,7),new Point(8,8),Map.of(),null);
            assertNotEquals(0x362920,canvas.getRGB(118,144)&0xffffff);
            var remembered = new Patch(patch.left(),patch.top(),patch.cells(),patch.memory(),patch.width(),patch.height(),
                    List.of(),FRONT.segments());
            ExploreMap.draw(output,new Tools.Box(0,0,256,256),remembered,new Point(7,7),new Point(8,8),Map.of(),null);
            assertEquals(0xb9c0c3,canvas.getRGB(118,144)&0xffffff);
            var camera = new CameraRig();
            camera.layout(900,600,new Tools.Box(0,42,900,558));
            look(camera,remembered,PLAYER);
            var icon = camera.screen(5.5,4,.64);
            assertNull(DoorClicks.hit(remembered,camera,icon.x(),icon.y()));
        } finally { output.dispose(); }
    }
}
