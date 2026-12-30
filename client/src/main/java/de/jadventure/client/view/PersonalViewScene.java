package de.jadventure.client.view;

import com.jme3.asset.AssetManager;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.scene.shape.Torus;
import com.jme3.math.FastMath;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** jMonkeyEngine scene built only from the recipient's confirmed personal projection. */
public final class PersonalViewScene {
    /** Root used exclusively for this viewport's terrain and figures. */
    private final Node root = new Node("personal-view");
    /** Confirmed current or remembered ground. */
    private final Node landscape = new Node("personal-terrain");
    /** Confirmed actor and floor markers. */
    private final Node bodies = new Node("personal-objects");
    /** Separate highlights for personally needed quest suppliers. */
    private final Node questHighlights = new Node("personal-quest-suppliers");
    /** Packaged jME asset loader for unshaded materials. */
    private final AssetManager assets;
    /** Currently released actor models keyed by their view appearance. */
    private final Map<Long, Node> figures = new HashMap<>();
    /** Currently drawn quest rings by exact target reference. */
    private final Map<Long, Geometry> questRings = new HashMap<>();
    /** Positive supplier references from the latest authorized quest projection. */
    private Set<Long> questSuppliers = Set.of();
    /** Local ring for the current authorized visual selection. */
    private final Geometry selection;
    /** Distinct local ring for the confirmed own figure, including overlap cases. */
    private final Geometry ownMarker;
    /** Distinct ring for the personally identified boss of the current attempt. */
    private final Geometry bossMarker;
    /** Shape and material shared by each active supplier ring. */
    private final Geometry questRing;
    /** Last rendered scene, with no view during resynchronization. */
    private PersonalViewState.Scene latest;

    /**
     * Attach one renderer's nodes to the V1-derived client camera's world.
     * @param parent application scene root
     * @param assets packaged jME asset loader
     */
    public PersonalViewScene(Node parent, AssetManager assets) {
        this.assets = assets;
        selection = marker("selection", .29f, new ColorRGBA(.95f, .89f, .44f, 1));
        ownMarker = marker("own-figure", .43f, new ColorRGBA(.35f, .91f, .96f, 1));
        bossMarker = marker("boss-attempt", .54f, new ColorRGBA(.98f, .34f, .49f, 1));
        questRing = marker("quest-supplier", .38f, new ColorRGBA(.99f, .71f, .12f, 1));
        root.attachChild(landscape);
        root.attachChild(bodies);
        root.attachChild(questHighlights);
        parent.attachChild(root);
    }

    /**
     * Create one local indicator ring laid flat on released ground.
     * @param name renderer node name
     * @param radius ground radius
     * @param color visible material color
     * @return detached ring for the indicated figure
     */
    private Geometry marker(String name, float radius, ColorRGBA color) {
        var ring = new Geometry(name, new Torus(20, 6, .014f, radius));
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setColor("Color", color);
        ring.setMaterial(material);
        ring.rotate(FastMath.HALF_PI, 0, 0);
        return ring;
    }

    /**
     * Update released terrain and actors, or clear them while the reducer requests a new baseline.
     * @param observed render-thread view, empty after loss or withdrawal
     */
    public void render(Optional<PersonalViewState.Scene> observed) {
        var scene = observed.orElse(null);
        if (scene == latest) {
            return;
        }
        if (scene == null) {
            landscape.detachAllChildren();
            bodies.detachAllChildren();
            figures.clear();
            selection.removeFromParent();
            ownMarker.removeFromParent();
            bossMarker.removeFromParent();
            clearQuestSuppliers();
            latest = null;
            return;
        }
        if (latest == null || !scene.terrain().equals(latest.terrain())) {
            landscape.detachAllChildren();
            landscape.attachChild(terrain(scene.terrain()));
        }
        boolean actorsChanged = latest == null || !scene.actors().equals(latest.actors());
        if (actorsChanged || !scene.items().equals(latest.items())
                || scene.terrain().eyeX() != latest.terrain().eyeX() || scene.terrain().eyeY() != latest.terrain().eyeY()) {
            renderObjects(scene);
        }
        var self = scene.actors().values().stream().filter(VisibleActor::getOwn).findFirst().orElse(null);
        if (self == null) {
            ownMarker.removeFromParent();
        } else {
            root.attachChild(ownMarker);
            ownMarker.setLocalTranslation((float) self.getX(), .046f, (float) -self.getY());
        }
        latest = scene;
        if (actorsChanged) {
            renderBossAttempt();
            if (!questSuppliers.isEmpty()) {
                renderQuestSuppliers();
            }
        }
    }

    /** Reconcile the world marker against the exact currently identified boss appearance. */
    private void renderBossAttempt() {
        var boss = latest.actors().values().stream().filter(VisibleActor::getBossAttemptActive)
                .filter(PersonalViewState::selectable)
                .filter(actor -> "npc".equals(actor.getForm()) && !actor.hasCorpseAnimal() && !"DEFEATED".equals(actor.getAnimation()))
                .findFirst().orElse(null);
        if (boss == null) {
            bossMarker.removeFromParent();
        } else {
            root.attachChild(bossMarker);
            bossMarker.setLocalTranslation((float) boss.getX(), .058f, (float) -boss.getY());
        }
    }

    /**
     * Gather every selectable figure at a pointer's world position without moving the observer.
     * @param east east coordinate of the pointer on the ground
     * @param north north coordinate of the pointer on the ground
     * @return all released identifying targets in this cell, ordered by target reference
     */
    public List<VisibleActor> targets(double east, double north) {
        if (latest == null) {
            return List.of();
        }
        return latest.actors().values().stream().filter(PersonalViewState::selectable)
                .filter(actor -> Math.floor(actor.getX()) == Math.floor(east) && Math.floor(actor.getY()) == Math.floor(north))
                .sorted(Comparator.comparingLong(VisibleActor::getReference)).toList();
    }

    /**
     * Build a single untextured mesh containing only released ground.
     * @param terrain personally confirmed visible and remembered fields
     * @return complete terrain geometry for the current observation window
     */
    private Geometry terrain(PersonalViewState.Terrain terrain) {
        int count = terrain.remembered().size();
        var vertices = new float[count * 12];
        var colors = new float[count * 16];
        var indices = new int[count * 6];
        int i = 0;
        for (var entry : terrain.remembered().entrySet()) {
            int east = ViewWire.x(entry.getKey());
            int north = ViewWire.y(entry.getKey());
            boolean current = terrain.visible().containsKey(entry.getKey());
            ColorRGBA paint = tile(entry.getValue(), current);
            float rise = current && entry.getValue() == '#' ? .09f : 0;
            float[] corners = {east, rise, -north, east + 1, rise, -north,
                    east + 1, rise, -north - 1, east, rise, -north - 1};
            System.arraycopy(corners, 0, vertices, i * 12, corners.length);
            for (int vertex = 0; vertex < 4; vertex++) {
                int channel = i * 16 + vertex * 4;
                colors[channel] = paint.r;
                colors[channel + 1] = paint.g;
                colors[channel + 2] = paint.b;
                colors[channel + 3] = 1;
            }
            int base = i * 4;
            int[] face = {base, base + 1, base + 2, base, base + 2, base + 3};
            System.arraycopy(face, 0, indices, i * 6, face.length);
            i++;
        }
        var mesh = new Mesh();
        mesh.setBuffer(VertexBuffer.Type.Position, 3, vertices);
        mesh.setBuffer(VertexBuffer.Type.Color, 4, colors);
        mesh.setBuffer(VertexBuffer.Type.Index, 3, indices);
        mesh.updateBound();
        var shape = new Geometry("released-floor", mesh);
        var material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        material.setBoolean("VertexColor", true);
        shape.setMaterial(material);
        return shape;
    }

    /**
     * Color fixed terrain by its released symbol and grant.
     * @param symbol open floor or an opaque or transparent obstacle
     * @param current whether the tile is presently visible
     * @return untextured fill color
     */
    private ColorRGBA tile(int symbol, boolean current) {
        if (!current) {
            float gray = symbol == '.' ? .31f : .23f;
            return new ColorRGBA(gray, gray, gray, 1);
        }
        return switch (symbol) {
            case '.' -> new ColorRGBA(.27f, .52f, .29f, 1);
            case '~' -> new ColorRGBA(.24f, .42f, .57f, 1);
            default -> new ColorRGBA(.43f, .37f, .29f, 1);
        };
    }

    /**
     * Draw the confirmed objects for this frame and omit all revoked observations.
     * @param scene confirmed latest scene
     */
    private void renderObjects(PersonalViewState.Scene scene) {
        bodies.detachAllChildren();
        figures.clear();
        for (var actor : scene.actors().values()) {
            var model = FigureModel.observed(assets, actor);
            figures.put(ViewWire.actorKey(actor), model);
            bodies.attachChild(model);
        }
        for (var item : scene.items().values()) {
            var model = FigureModel.piece(assets, item);
            model.setName(item.getId());
            model.setLocalTranslation((float) item.getX(), .06f, (float) -item.getY());
            bodies.attachChild(model);
        }
    }

    /**
     * Animate only the currently released models without changing their confirmed positions.
     * @param time local scene time
     * @param gesture normalised fraction of the observer's preview gesture, or zero
     */
    public void animate(float time, float gesture) {
        if (latest != null) {
            latest.actors().forEach((key, actor) -> FigureModel.animate(figures.get(key),
                    actor.getAnimation(), time, actor.getOwn() ? gesture : 0));
        }
    }

    /**
     * Mark an identified actor for display while it remains authorized.
     * @param actor exact current selection, or null when dropped
     */
    public void select(VisibleActor actor) {
        if (!PersonalViewState.selectable(actor)) {
            selection.removeFromParent();
        } else {
            root.attachChild(selection);
            selection.setLocalTranslation((float) actor.getX(), .035f, (float) -actor.getY());
        }
    }

    /**
     * Mark only matching living NPCs in the current personal scene.
     * @param references exact supplier targets granted by the latest private journal, or empty after loss
     */
    public void markQuestSuppliers(Set<Long> references) {
        if (latest == null || questSuppliers.equals(references)) {
            return;
        }
        questSuppliers = Set.copyOf(references);
        if (questSuppliers.isEmpty()) {
            clearQuestSuppliers();
        } else {
            renderQuestSuppliers();
        }
    }

    /** Reconcile highlights against the current actor positions and identifying references. */
    private void renderQuestSuppliers() {
        var current = new HashSet<Long>();
        for (var actor : latest.actors().values()) {
            long reference = actor.getReference();
            if (!questSuppliers.contains(reference) || !PersonalViewState.selectable(actor) || !"npc".equals(actor.getForm())
                    || actor.hasCorpseAnimal() || "DEFEATED".equals(actor.getAnimation())
                    || actor.getInspection().hasLifePercent() && actor.getInspection().getLifePercent() == 0) {
                continue;
            }
            current.add(reference);
            var ring = questRings.computeIfAbsent(reference, key -> {
                var geometry = questRing.clone(false);
                questHighlights.attachChild(geometry);
                return geometry;
            });
            ring.setLocalTranslation((float) actor.getX(), .052f, (float) -actor.getY());
        }
        questRings.entrySet().removeIf(entry -> {
            if (current.contains(entry.getKey())) {
                return false;
            }
            entry.getValue().removeFromParent();
            return true;
        });
    }

    /** Release all previously marked quest targets with their geometry. */
    private void clearQuestSuppliers() {
        questSuppliers = Set.of();
        questHighlights.detachAllChildren();
        questRings.clear();
    }

    /** Detach only this personal scene when leaving or losing the visit. */
    public void close() {
        clearQuestSuppliers();
        root.removeFromParent();
    }
}
