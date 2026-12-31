package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.math.Vector3f;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import de.jadventure.client.CameraRig.Point;
import de.jadventure.client.CameraRig.Viewport;
import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.client.view.PersonalViewState;
import de.jadventure.client.view.PersonalViewState.Terrain;
import de.jadventure.facade.game.client.protocol.QuestGuide;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.ViewWire;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static de.jadventure.client.view.PersonalViewState.Outcome.APPLIED;
import static de.jadventure.client.view.PersonalViewState.Outcome.REBUILD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify the drawable and clickable extent of the authorized exploration panel.
 *
 * <p>The fixtures include visible and remembered terrain, hidden cells, quest
 * guides and changes in player position. Only known cells can be clicked. An
 * authority change removes the old terrain and guidance from the drawn view.</p>
 */
@Tag("JADV-227")
@Tag("JADV-227/L")
@Tag("JADV-232")
class PersonalExplorationMapTest {
    /** A layout whose width fits cells while leaving a vertical margin around the map. */
    private static final Box PANE = new Box(10, 20, 160, 100);
    /** A one-pixel-per-cell pane for the generated two-profile camera window. */
    private static final Box FIXTURE_PANE = new Box(0, 0, ViewWire.SIDE, 8);

    /**
     * Current and recalled tiles have distinct layers, and clicks honor the north-up fit and unknown cells.
     * @throws IOException if the optional two-profile wire fixture cannot be read
     */
    @Test
    void drawsOnlyReleasedTerrainAndPicksKnownCells() throws IOException {
        var map = new PersonalExplorationMap(assets());
        var terrain = terrain(4.5, 6.5);
        var drawn = map.draw(terrain, PANE, 360, 12, 1);
        var tiles = (Geometry) drawn.getChild("exploration-tiles");
        var colors = (FloatBuffer) tiles.getMesh().getBuffer(VertexBuffer.Type.Color).getData();
        assertEquals(8, tiles.getMesh().getVertexCount());
        assertEquals(colors.get(0), colors.get(1));
        assertEquals(colors.get(1), colors.get(2));
        assertNotEquals(colors.get(16), colors.get(17));
        assertEquals(new Point(4.5, 6.5), PersonalExplorationMap.knownGround(terrain, PANE, 30, 50));
        assertEquals(new Point(5.5, 5.5), PersonalExplorationMap.knownGround(terrain, PANE, 70, 90));
        assertNull(PersonalExplorationMap.knownGround(terrain, PANE, 70, 50));
        assertNull(PersonalExplorationMap.knownGround(terrain, PANE, 30, 25));
        assertNull(PersonalExplorationMap.knownGround(terrain, PANE, 170, 90));

        String fixture = System.getProperty("jadventure.view.fixture");
        if (fixture != null) {
            checksServerFixture(map, Path.of(fixture));
        }
    }

    /** Observer movement and resizing reuse the terrain batch, while a lost baseline empties it. */
    @Test
    void repositionsThePlayerAndDropsTheBatchOnWithdrawal() {
        var map = new PersonalExplorationMap(assets());
        var terrain = terrain(4.5, 6.5);
        var node = map.draw(terrain, PANE, 360, 12, 1);
        var tiles = (Geometry) node.getChild("exploration-tiles");
        var marker = node.getChild("exploration-player");
        var mesh = tiles.getMesh();
        var initialMarker = marker.getLocalTranslation().clone();
        var moved = terrain(5.5, 5.5);
        map.draw(moved, new Box(0, 0, 80, 60), 720, 15, .55f);
        assertSame(mesh, tiles.getMesh());
        assertNotEquals(initialMarker, marker.getLocalTranslation());
        assertNull(PersonalExplorationMap.knownGround(null, PANE, 30, 50));

        map.clear();
        assertEquals(0, node.getQuantity());
        assertNotEquals(mesh, tiles.getMesh());
    }

    /** Draw only personally known exact guides and withdraw them with the current grant. */
    @Test
    @Tag("JADV-236")
    void marksOnlyDistinctKnownQuestCellsInsideTheCurrentWindow() {
        var map = new PersonalExplorationMap(assets());
        int visible = ViewWire.pair(4, 6);
        int remembered = ViewWire.pair(5, 5);
        int beyondWindow = ViewWire.pair(110, 5);
        var terrain = new Terrain(ViewWire.pair(4, 5), ViewWire.pair(111, 6), 4.5, 6.5,
                Map.of(visible, (int) '~'), Map.of(visible, (int) '~', remembered, (int) '.', beyondWindow, (int) '.'));
        var current = QuestGuide.newBuilder().setExploredCell(visible).build();
        var memory = QuestGuide.newBuilder().setExploredCell(remembered).build();
        var direction = QuestGuide.newBuilder().setDirection(10).build();
        var guides = List.of(current, memory, current, direction, QuestGuide.getDefaultInstance(),
                QuestGuide.newBuilder().setExploredCell(ViewWire.pair(6, 6)).build(),
                QuestGuide.newBuilder().setExploredCell(beyondWindow).build(),
                QuestGuide.newBuilder().setExploredCell(-1).build());

        var mapNode = map.draw(terrain, PANE, 360, 12, 1, guides);
        var markers = (Node) mapNode.getChild("exploration-quests");
        assertEquals(2, markers.getQuantity());
        assertEquals(new Vector3f(.5f, 1.5f, 2), markers.getChild(0).getLocalTranslation());
        assertEquals(new Vector3f(1.5f, .5f, 2), markers.getChild(1).getLocalTranslation());
        assertNotNull(mapNode.getChild("exploration-player"));
        var original = markers.getChild(0);
        map.draw(terrain, new Box(0, 0, 40, 10), 360, 12, .55f, guides);
        assertSame(original, markers.getChild(0));
        assertEquals(new Vector3f(.5f, 1.5f, 2), original.getLocalTranslation());

        map.draw(terrain, PANE, 360, 12, 1, List.of(direction));
        assertNull(mapNode.getChild("exploration-quests"));
        assertEquals(0, markers.getQuantity());
        map.draw(terrain, PANE, 360, 12, 1, guides);
        map.draw(null, PANE, 360, 12, 1, guides);
        assertEquals(0, mapNode.getQuantity());
        assertEquals(0, markers.getQuantity());
    }

    /**
     * Check both real, separately scoped server observations, their chunk crossing and the filtered rebuild.
     * @param map desktop renderer using the local graphics assets
     * @param fixture server's generated P232 frames
     * @throws IOException if a generated frame cannot be decoded
     */
    private void checksServerFixture(PersonalExplorationMap map, Path fixture) throws IOException {
        var west = new PersonalViewState();
        var east = new PersonalViewState();
        west.enter(7, 1);
        east.enter(12, 1);
        assertEquals(APPLIED, west.apply(read(fixture, "west-baseline")));
        assertEquals(APPLIED, east.apply(read(fixture, "east-baseline")));
        var initialWest = west.scene().orElseThrow();
        var initialEast = east.scene().orElseThrow().terrain();
        assertNull(PersonalExplorationMap.knownGround(initialWest.terrain(), FIXTURE_PANE, 37.5f, 4.5f));
        assertEquals(new Point(37.5, 3.5),
                PersonalExplorationMap.knownGround(initialEast, FIXTURE_PANE, 37.5f, 4.5f));

        var camera = new CameraRig();
        camera.layout(960, 600, new Viewport(0, 0, 740, 600));
        frameCamera(camera, initialWest.terrain());
        var destination = PersonalExplorationMap.knownGround(initialWest.terrain(), FIXTURE_PANE, 30.5f, 4.5f);
        assertNotNull(destination);
        camera.lookAt(destination.x(), destination.y());
        assertFalse(camera.following());
        assertEquals(destination, camera.centre());
        assertSame(initialWest, west.scene().orElseThrow());
        assertEquals(31.5, initialWest.terrain().eyeX());

        assertEquals(APPLIED, west.apply(read(fixture, "west-step")));
        var crossed = west.scene().orElseThrow().terrain();
        frameCamera(camera, crossed);
        assertEquals(32.5, crossed.eyeX());
        assertFalse(camera.following());
        assertEquals(destination, camera.centre());
        assertEquals(new Point(32.5, 3.5), PersonalExplorationMap.knownGround(crossed, FIXTURE_PANE, 32.5f, 4.5f));
        var drawing = map.draw(crossed, FIXTURE_PANE, 360, 12, 1);

        var lost = read(fixture, "west-lost");
        var gap = read(fixture, "west-gap");
        var uninterrupted = new PersonalViewState();
        uninterrupted.enter(7, 1);
        assertEquals(APPLIED, uninterrupted.apply(read(fixture, "west-baseline")));
        assertEquals(APPLIED, uninterrupted.apply(read(fixture, "west-step")));
        assertEquals(APPLIED, uninterrupted.apply(lost));
        var visible = uninterrupted.scene().orElseThrow();
        long reference = visible.actors().values().stream().filter(actor -> "East".equals(actor.getName()))
                .findFirst().orElseThrow().getReference();
        assertNotNull(DesktopTargetChoice.authorized(visible, reference));
        assertEquals(APPLIED, uninterrupted.apply(gap));
        assertNull(DesktopTargetChoice.authorized(uninterrupted.scene().orElseThrow(), reference));

        assertEquals(REBUILD, west.apply(gap));
        camera.clearTerrain();
        map.draw(west.scene().map(PersonalViewState.Scene::terrain).orElse(null), FIXTURE_PANE, 360, 12, 1);
        assertEquals(0, drawing.getQuantity());
        assertTrue(camera.following());
        assertEquals(APPLIED, west.apply(read(fixture, "west-rebuild")));
        var rebuilt = west.scene().orElseThrow();
        frameCamera(camera, rebuilt.terrain());
        assertEquals(new Point(32.5, 3.5), camera.centre());
        assertEquals(new Point(37.5, 3.5), PersonalExplorationMap.knownGround(rebuilt.terrain(), FIXTURE_PANE, 37.5f, 4.5f));
        assertFalse(rebuilt.terrain().visible().containsKey(ViewWire.pair(37, 3)));
        assertNull(DesktopTargetChoice.authorized(rebuilt, reference));
        assertSame(initialEast, east.scene().orElseThrow().terrain());
    }

    /**
     * Frame the followed player from the same authorized terrain data used by the desktop.
     * @param camera current camera
     * @param terrain confirmed terrain and observer position
     */
    private static void frameCamera(CameraRig camera, Terrain terrain) {
        camera.accept(terrain.eyeX(), terrain.eyeY(), ViewWire.x(terrain.extent()) + 1, ViewWire.y(terrain.extent()) + 1);
    }

    /**
     * Load one captured frame without introducing additional observations.
     * @param fixture phase output folder of the server proof
     * @param stem requested filename without extension
     * @return complete captured account envelope
     * @throws IOException if the file is absent or invalid
     */
    private Transport read(Path fixture, String stem) throws IOException {
        return Transport.parseFrom(Files.readAllBytes(fixture.resolve(stem + ".bin")));
    }

    /**
     * Construct one small window away from the zero origin.
     * @param eyeX confirmed east position
     * @param eyeY confirmed north position
     * @return authorized terrain with one observed and one recalled cell
     */
    private Terrain terrain(double eyeX, double eyeY) {
        int current = ViewWire.pair(4, 6);
        return new Terrain(ViewWire.pair(4, 5), ViewWire.pair(7, 6), eyeX, eyeY,
                Map.of(current, (int) '~'), Map.of(current, (int) '~', ViewWire.pair(5, 5), (int) '.'));
    }

    /** {@return an asset manager for the existing unshaded material without an OpenGL context} */
    private DesktopAssetManager assets() {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        return assets;
    }
}
