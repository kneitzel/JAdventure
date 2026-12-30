package de.jadventure.client;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.shape.Box;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import java.util.List;

/**
 * Render the local meadow projection from confirmed generated play frames.
 *
 * <p>Call {@link #apply(Play)} with a server-confirmed frame. The scene replaces its
 * released markers and remembers the accepted data for the local demo's diagnostics.
 * Network progress and player actions are owned by {@link MeadowSession}.</p>
 */
final class LocalMeadowScene {
    /** Node for immutable tiles determined by the first extent. */
    private final Node floor = new Node("Fundwiese");
    /** Confirmed ground pieces and player markers. */
    private final Node objects = new Node("Confirmed objects");
    /** Unshaded material in use by the menu preview. */
    private final AssetManager assets;
    /** Latest confirmed frame, whose geometry is attached. */
    private Play confirmed = Play.getDefaultInstance();
    /** Visible props derived from the scene nodes after application. */
    private List<String> rendered = List.of();

    /**
     * Attach one local Fundwiese scene.
     * @param root world root of the current application
     * @param assets packaged jME material loader
     */
    LocalMeadowScene(Node root, AssetManager assets) {
        root.attachChild(floor);
        root.attachChild(objects);
        this.assets = assets;
    }

    /**
     * Update the visible scene from a confirmed frame.
     * @param frame server projection for this profile
     */
    void apply(Play frame) {
        if (!confirmed.hasTerrain()) {
            int extent = frame.getTerrain().getExtent();
            for (int y = 0; y <= extent >>> 15; y++) {
                for (int x = 0; x <= (extent & 0x7fff); x++) {
                    var color = ((x + y) & 1) == 0 ? new ColorRGBA(.27f, .52f, .29f, 1)
                            : new ColorRGBA(.33f, .58f, .32f, 1);
                    floor.attachChild(box("tile", x + .5, -.07, y + .5, .49f, .06f, .49f, color));
                }
            }
        }
        confirmed = frame;
        objects.detachAllChildren();
        frame.getItemsList().stream().filter(VisibleItem::hasX).forEach(item -> {
            boolean shield = "SHIELD".equals(item.getType());
            objects.attachChild(box("ground " + item.getId(), item.getX(), .13, item.getY(),
                    .16f, .09f, .16f, shield ? ColorRGBA.Orange : ColorRGBA.Gray));
        });
        frame.getActorsList().forEach(actor -> {
            var figure = new Node("actor " + actor.getName());
            figure.setLocalTranslation((float) actor.getX(), 0, (float) -actor.getY());
            var color = "Robin".equals(actor.getName()) ? ColorRGBA.Cyan : ColorRGBA.Magenta;
            figure.attachChild(box("body", 0, .26, 0, .16f, .24f, .15f, color));
            figure.attachChild(box("head", 0, .56, 0, .12f, .10f, .12f, ColorRGBA.White));
            if (actor.getEquipmentList().contains("SHIELD")) {
                figure.attachChild(box("shield " + actor.getName(), -.22, .30, -.15,
                        .14f, .18f, .05f, ColorRGBA.Orange));
            }
            objects.attachChild(figure);
        });
        rendered = objects.getChildren().stream().flatMap(child -> {
            if (child instanceof Node actor && actor.getQuantity() == 3) {
                return java.util.stream.Stream.of(actor.getName(), actor.getChild(2).getName());
            }
            return java.util.stream.Stream.of(child.getName());
        }).toList();
    }

    /**
     * Obtain the state actually attached to the scene.
     * @return current confirmed frame
     */
    Play confirmed() {
        return confirmed;
    }

    /**
     * Obtain actual scene marker names for the packaged window probe.
     * @return attached player, ground item and shield markers
     */
    List<String> rendered() {
        return rendered;
    }

    /**
     * Build an untextured, colored marker in east/north world coordinates.
     * @param name marker name
     * @param east east coordinate
     * @param height height above the ground
     * @param north north coordinate
     * @param width half-width
     * @param tall half-height
     * @param depth half-depth
     * @param color material color
     * @return placed marker
     */
    private Geometry box(String name, double east, double height, double north,
                         float width, float tall, float depth, ColorRGBA color) {
        var geometry = new Geometry(name, new Box(width, tall, depth));
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", color);
        geometry.setMaterial(material);
        geometry.setLocalTranslation((float) east, (float) height, (float) -north);
        return geometry;
    }
}
