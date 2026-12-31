package de.jadventure.client;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.material.RenderState.BlendMode;
import com.jme3.math.ColorRGBA;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.scene.shape.Quad;
import com.jme3.util.BufferUtils;
import de.jadventure.client.CameraRig.Point;
import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.client.view.PersonalViewState.Terrain;
import de.jadventure.facade.game.client.protocol.QuestGuide;
import de.jadventure.facade.game.client.protocol.ViewWire;
import java.util.List;

/**
 * Draw the released personal exploration window in an independent tool panel.
 *
 * <p>Draw the current or remembered symbols from the supplied terrain. Pointer
 * coordinates are interpreted using the same north-up panel projection:
 * {@link #knownGround(Terrain, Box, float, float)} returns a ground point only
 * where the projection knows a cell. It neither grants movement nor changes
 * the main camera. Quest guides and the player marker are overlays over the
 * released terrain. Clear the node when its personal authority ends.</p>
 */
final class PersonalExplorationMap {
    /** Current open terrain. */
    private static final ColorRGBA FLOOR = new ColorRGBA(.27f, .52f, .29f, 1);
    /** Current water terrain. */
    private static final ColorRGBA WATER = new ColorRGBA(.24f, .42f, .57f, 1);
    /** Current terrain of another known kind. */
    private static final ColorRGBA OBSTACLE = new ColorRGBA(.53f, .42f, .31f, 1);
    /** Personally remembered open terrain. */
    private static final ColorRGBA RECALLED_FLOOR = new ColorRGBA(.36f, .36f, .36f, 1);
    /** Personally remembered terrain of another known kind. */
    private static final ColorRGBA RECALLED_OBSTACLE = new ColorRGBA(.27f, .27f, .27f, 1);
    /** Current confirmed player position. */
    private static final ColorRGBA PLAYER = new ColorRGBA(1, .83f, .38f, 1);
    /** Outline for an authorized quest destination. */
    private static final ColorRGBA QUEST = new ColorRGBA(.95f, .65f, .25f, 1);
    /** Maximum personal journal pins in the generated guide list. */
    private static final int GUIDE_LIMIT = 20;
    /** Persistent GUI transform shared by the terrain and player marker. */
    private final Node node = new Node("exploration-map");
    /** Vertex-colored tiles in one batched mesh. */
    private final Geometry tiles = new Geometry("exploration-tiles");
    /** Separate fixed quad so a moving player need not rebuild the terrain mesh. */
    private final Geometry marker = new Geometry("exploration-player", new Quad(1, 1));
    /** Guide geometries, independent of the terrain batch and the own marker. */
    private final Node questMarkers = new Node("exploration-quests");
    /** Reused diamond outline for each drawable destination. */
    private final Mesh questShape = questShape();
    /** Shared tool opacity for all current destinations. */
    private final Material questMaterial;
    /** Exact packed cells currently marked in the tool. */
    private List<Integer> markedCells = List.of();
    /** Last map used to build the mesh, cleared when the panel loses the scene. */
    private Terrain rendered;
    /** Last opacity installed in the GUI materials. */
    private float renderedOpacity = -1;

    /**
     * Create the client-side map shapes using the desktop's existing unshaded materials.
     * @param assets local packaged material loader
     */
    PersonalExplorationMap(AssetManager assets) {
        tiles.setMaterial(material(assets, true));
        marker.setMaterial(material(assets, false));
        questMaterial = material(assets, false);
    }

    /**
     * Place the current map in a pane with no quest markers.
     * @param terrain confirmed terrain, or null during withdrawal or a missing baseline
     * @param box available pane rectangle in physical framebuffer pixels
     * @param framebufferHeight height used to convert a top-left pane position into jME GUI coordinates
     * @param layer GUI depth above the pane background and below labels
     * @param opacity current tool opacity between zero and one
     * @return reusable node for the current overlay
     */
    Node draw(Terrain terrain, Box box, int framebufferHeight, int layer, float opacity) {
        return draw(terrain, box, framebufferHeight, layer, opacity, List.of());
    }

    /**
     * Place the current map in a pane and draw only authorized exact guides on known cells.
     * @param terrain confirmed terrain, or null during withdrawal or a missing baseline
     * @param box available pane rectangle in physical framebuffer pixels
     * @param framebufferHeight height used to convert a top-left pane position into jME GUI coordinates
     * @param layer GUI depth above the pane background and below labels
     * @param opacity current tool opacity between zero and one
     * @param guides currently released personal quest guides
     * @return reusable node for the current overlay
     */
    Node draw(Terrain terrain, Box box, int framebufferHeight, int layer, float opacity, List<QuestGuide> guides) {
        var projection = Projection.fit(terrain, box);
        if (projection == null) {
            clear();
            return node;
        }
        if (!sameLayers(terrain)) {
            var mesh = mesh(terrain, projection);
            tiles.setMesh(mesh);
            if (mesh.getVertexCount() > 0) {
                node.attachChild(tiles);
            } else {
                tiles.removeFromParent();
            }
        }
        rendered = terrain;

        node.setLocalTranslation(projection.left(), framebufferHeight - projection.top() - projection.height(), layer);
        node.setLocalScale(projection.cell(), projection.cell(), 1);
        placePlayer(terrain, projection);
        placeGuides(terrain, projection, guides);
        if (renderedOpacity != opacity) {
            tiles.getMaterial().setColor("Color", new ColorRGBA(1, 1, 1, opacity));
            marker.getMaterial().setColor("Color", new ColorRGBA(PLAYER.r, PLAYER.g, PLAYER.b, opacity));
            questMaterial.setColor("Color", new ColorRGBA(QUEST.r, QUEST.g, QUEST.b, opacity));
            renderedOpacity = opacity;
        }
        return node;
    }

    /**
     * Withdraw the map rendering and release old vertex data, including when a hidden pane is not drawn.
     */
    void clear() {
        if (rendered != null) {
            tiles.setMesh(new Mesh());
            rendered = null;
        }
        markedCells = List.of();
        questMarkers.detachAllChildren();
        node.detachAllChildren();
    }

    /**
     * Pick a known cell in the released map. The return value describes only a local camera anchor.
     * @param terrain current confirmed private terrain, or null without an authorized view
     * @param box same framebuffer rectangle used for drawing
     * @param x pointer column from the left of the framebuffer
     * @param y pointer row from the top of the framebuffer
     * @return center of the released visible or remembered cell, or null for unknown or out-of-pane input
     */
    static Point knownGround(Terrain terrain, Box box, float x, float y) {
        var projection = Projection.fit(terrain, box);
        if (projection == null || !projection.contains(x, y)) {
            return null;
        }
        int east = projection.east() + Math.min(projection.columns() - 1, (int) ((x - projection.left()) / projection.cell()));
        int north = projection.north() + projection.rows() - 1
                - Math.min(projection.rows() - 1, (int) ((y - projection.top()) / projection.cell()));
        int cell = ViewWire.pair(east, north);
        if (knownCell(terrain, cell)) {
            return new Point(east + .5, north + .5);
        }
        return null;
    }

    /**
     * Decide whether the rendered terrain can be reused independently of the observer coordinates and layout.
     * @param terrain current confirmed view
     * @return whether the same authorized tile data is already in the mesh
     */
    private boolean sameLayers(Terrain terrain) {
        return rendered == terrain || rendered != null && rendered.origin() == terrain.origin()
                && rendered.extent() == terrain.extent() && rendered.visible().equals(terrain.visible())
                && rendered.remembered().equals(terrain.remembered());
    }

    /**
     * Keep the confirmed player position distinguishable on a small dock while staying inside the map bounds.
     * @param terrain current confirmed view
     * @param projection fitted bounded map
     */
    private void placePlayer(Terrain terrain, Projection projection) {
        float size = Math.min(Math.min(projection.columns(), projection.rows()), Math.max(.72f, 4 / projection.cell()));
        float x = Math.clamp((float) (terrain.eyeX() - projection.east()) - size / 2, 0, projection.columns() - size);
        float y = Math.clamp((float) (terrain.eyeY() - projection.north()) - size / 2, 0, projection.rows() - size);
        marker.setLocalScale(size, size, 1);
        marker.setLocalTranslation(x, y, 1);
        node.attachChild(marker);
    }

    /**
     * Retain only explicit guide cells in the current personal map.
     * @param terrain authorized personal terrain
     * @param cell packed absolute coordinates
     * @return whether the cell has been personally observed
     */
    private static boolean knownCell(Terrain terrain, int cell) {
        return terrain.visible().containsKey(cell) || terrain.remembered().containsKey(cell);
    }

    /**
     * Reuse bounded quest outlines without turning coarse directions into positions.
     * @param terrain confirmed personal terrain
     * @param projection fitted bounds of the current terrain window
     * @param guides authorized exact or coarse guide variants
     */
    private void placeGuides(Terrain terrain, Projection projection, List<QuestGuide> guides) {
        var cells = guides.stream().limit(GUIDE_LIMIT)
                .filter(QuestGuide::hasExploredCell)
                .map(QuestGuide::getExploredCell)
                .filter(cell -> projection.containsCell(cell) && knownCell(terrain, cell))
                .distinct().toList();
        if (!markedCells.equals(cells)) {
            questMarkers.detachAllChildren();
            for (int ignored = 0; ignored < cells.size(); ignored++) {
                var shape = new Geometry("exploration-quest-guide", questShape);
                shape.setMaterial(questMaterial);
                questMarkers.attachChild(shape);
            }
            markedCells = cells;
        }
        if (cells.isEmpty()) {
            questMarkers.removeFromParent();
            return;
        }
        node.attachChild(questMarkers);
        float desired = Math.max(.94f, 9 / projection.cell());
        for (int index = 0; index < cells.size(); index++) {
            int cell = cells.get(index);
            float east = ViewWire.x(cell) - projection.east() + .5f;
            float north = ViewWire.y(cell) - projection.north() + .5f;
            float edge = Math.min(Math.min(east, projection.columns() - east),
                    Math.min(north, projection.rows() - north));
            float size = Math.min(desired, 2 * edge);
            var shape = questMarkers.getChild(index);
            shape.setLocalScale(size, size, 1);
            shape.setLocalTranslation(east, north, 2);
        }
    }

    /** {@return a unit diamond outline with a transparent center over the player marker} */
    private static Mesh questShape() {
        var shape = new Mesh();
        shape.setBuffer(VertexBuffer.Type.Position, 3, new float[] {
                .5f, 0, 0, 0, .5f, 0, -.5f, 0, 0, 0, -.5f, 0,
                .32f, 0, 0, 0, .32f, 0, -.32f, 0, 0, 0, -.32f, 0
        });
        shape.setBuffer(VertexBuffer.Type.Index, 3, new int[] {
                0, 1, 5, 0, 5, 4, 1, 2, 6, 1, 6, 5, 2, 3, 7, 2, 7, 6, 3, 0, 4, 3, 4, 7
        });
        shape.updateBound();
        return shape;
    }

    /**
     * Build one bounded mesh of just the tiles present in the confirmed view.
     * @param terrain original authorized symbol maps
     * @param projection bounds of the released terrain window in cells
     * @return batched geometry buffers, empty when the view contains no symbols
     */
    private static Mesh mesh(Terrain terrain, Projection projection) {
        int capacity = Math.min(projection.columns() * projection.rows(), terrain.visible().size() + terrain.remembered().size());
        var positions = BufferUtils.createFloatBuffer(capacity * 12);
        var colors = BufferUtils.createFloatBuffer(capacity * 16);
        var indices = BufferUtils.createIntBuffer(capacity * 6);
        int base = 0;
        for (int north = 0; north < projection.rows(); north++) {
            for (int east = 0; east < projection.columns(); east++) {
                int cell = ViewWire.pair(projection.east() + east, projection.north() + north);
                Integer visible = terrain.visible().get(cell);
                Integer symbol = visible == null ? terrain.remembered().get(cell) : visible;
                if (symbol == null) {
                    continue;
                }
                positions.put(east).put(north).put(0).put(east + 1).put(north).put(0)
                        .put(east + 1).put(north + 1).put(0).put(east).put(north + 1).put(0);
                var fill = tileColor(symbol, visible != null);
                for (int corner = 0; corner < 4; corner++) {
                    colors.put(fill.r).put(fill.g).put(fill.b).put(fill.a);
                }
                indices.put(base).put(base + 1).put(base + 2).put(base).put(base + 2).put(base + 3);
                base += 4;
            }
        }
        var mesh = new Mesh();
        if (base > 0) {
            mesh.setBuffer(VertexBuffer.Type.Position, 3, positions.flip());
            mesh.setBuffer(VertexBuffer.Type.Color, 4, colors.flip());
            mesh.setBuffer(VertexBuffer.Type.Index, 3, indices.flip());
            mesh.updateBound();
        }
        return mesh;
    }

    /**
     * Color only released symbols according to the current or recall layer.
     * @param symbol fixed terrain symbol from the confirmed view
     * @param visible whether the player currently observes the cell
     * @return opaque per-vertex color before applying the tool opacity
     */
    private static ColorRGBA tileColor(int symbol, boolean visible) {
        if (!visible) {
            return symbol == '.' ? RECALLED_FLOOR : RECALLED_OBSTACLE;
        }
        return switch (symbol) {
            case '.' -> FLOOR;
            case '~' -> WATER;
            default -> OBSTACLE;
        };
    }

    /**
     * Supply the same local GUI material used by the desktop and preserve translucent tools.
     * @param assets packaged loader
     * @param vertexColor whether the color is supplied per terrain vertex
     * @return unshaded GUI material with alpha blending
     */
    private static Material material(AssetManager assets, boolean vertexColor) {
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setBoolean("VertexColor", vertexColor);
        material.getAdditionalRenderState().setDepthTest(false);
        material.getAdditionalRenderState().setDepthWrite(false);
        material.getAdditionalRenderState().setBlendMode(BlendMode.Alpha);
        return material;
    }

    /**
     * North-up placement of the released window in a rectangular pane.
     * @param east first absolute map column
     * @param north first absolute map row
     * @param columns released window width in cells
     * @param rows released window height in cells
     * @param left first framebuffer column from the left
     * @param top first framebuffer row from the top
     * @param cell framebuffer pixels per map cell
     */
    private record Projection(int east, int north, int columns, int rows, float left, float top, float cell) {
        /**
         * Fit square cells within the tool and clip the window to the map extent.
         * @param terrain confirmed terrain or null
         * @param box available region in the pane
         * @return projection or null when the view or pane is empty
         */
        private static Projection fit(Terrain terrain, Box box) {
            if (terrain == null || box.width() <= 0 || box.height() <= 0) {
                return null;
            }
            int east = ViewWire.x(terrain.origin());
            int north = ViewWire.y(terrain.origin());
            int columns = Math.min(ViewWire.SIDE, ViewWire.x(terrain.extent()) - east + 1);
            int rows = Math.min(ViewWire.SIDE, ViewWire.y(terrain.extent()) - north + 1);
            if (columns <= 0 || rows <= 0) {
                return null;
            }
            float cell = Math.min(box.width() / columns, box.height() / rows);
            float left = box.x() + (box.width() - columns * cell) / 2;
            float top = box.y() + (box.height() - rows * cell) / 2;
            return new Projection(east, north, columns, rows, left, top, cell);
        }

        /** {@return fitted vertical extent in framebuffer pixels} */
        private float height() {
            return rows * cell;
        }

        /**
         * Reject input outside the half-open projected bounds.
         * @param x framebuffer column
         * @param y framebuffer row from the top
         * @return whether the pointer is over a map cell
         */
        private boolean contains(float x, float y) {
            return x >= left && y >= top && x < left + columns * cell && y < top + rows * cell;
        }

        /**
         * Check exact cell coordinates before projecting an authorized guide.
         * @param packed absolute cell using the two wire coordinate axes
         * @return whether the cell lies in the displayed window
         */
        private boolean containsCell(int packed) {
            int x = ViewWire.x(packed);
            int y = ViewWire.y(packed);
            return x >= east && x < east + columns && y >= north && y < north + rows;
        }
    }
}
