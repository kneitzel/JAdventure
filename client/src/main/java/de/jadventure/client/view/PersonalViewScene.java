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
import de.jadventure.facade.game.client.protocol.VisibleItem;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Maintain the jMonkeyEngine scene for one recipient's released personal view.
 *
 * <p>Render the result of {@link PersonalViewState#scene()} from the render thread.
 * Terrain, actors, items and decoration derive from that scene. An empty view
 * withdraws the displayed world and its selection. An actor observation key can
 * retain geometry across releases without becoming an interaction reference.
 * Call {@link #animate(double, float)} for the current render time. Rendered clip
 * phases use confirmed observation time, while hit tests and selection refer to
 * the current rendered scene. {@link PersonalViewState} owns the validity and
 * lifetime of the data. {@link FigureModel} owns its visual translation.</p>
 */
public final class PersonalViewScene {
    /** Root used exclusively for this viewport's terrain and figures. */
    private final Node root = new Node("personal-view");
    /** Confirmed current or remembered ground. */
    private final Node landscape = new Node("personal-terrain");
    /** Confirmed actor and floor markers. */
    private final Node bodies = new Node("personal-objects");
    /** Artwork follows the current personal release and can be redrawn independently of ground. */
    private final Node decorations = new Node("personal-decorations");
    /** Reuses decoded floor textures across the visits rendered by this scene. */
    private final CourtyardScene courtyard;
    /** Separate highlights for personally needed quest suppliers. */
    private final Node questHighlights = new Node("personal-quest-suppliers");
    /** Packaged jME asset loader for unshaded materials. */
    private final AssetManager assets;
    /** Currently released actor holders and phase clocks keyed by their personal appearance. */
    private final Map<Long, AnimatedFigure> figures = new HashMap<>();
    /** Ground item geometry for the latest authorized item projection. */
    private List<Node> groundPieces = List.of();
    /** Selection marker's exact identifying reference, or zero when absent. */
    private long selected;
    /** Most recent monotonic render time in seconds. */
    private double sceneTime;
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
        courtyard = new CourtyardScene(assets);
        selection = marker("selection", .29f, new ColorRGBA(.95f, .89f, .44f, 1));
        ownMarker = marker("own-figure", .43f, new ColorRGBA(.35f, .91f, .96f, 1));
        bossMarker = marker("boss-attempt", .54f, new ColorRGBA(.98f, .34f, .49f, 1));
        questRing = marker("quest-supplier", .38f, new ColorRGBA(.99f, .71f, .12f, 1));
        OriginalModels.illuminate(root);
        root.attachChild(landscape);
        root.attachChild(decorations);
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
            decorations.detachAllChildren();
            bodies.detachAllChildren();
            figures.clear();
            groundPieces = List.of();
            selected = 0;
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
        if (latest == null || !scene.terrain().decorations().equals(latest.terrain().decorations())) {
            decorations.detachAllChildren();
            decorations.attachChild(courtyard.create(scene.terrain().decorations()));
        }
        boolean actorsChanged = latest == null || !scene.actors().equals(latest.actors());
        if (actorsChanged || scene.tick() != latest.tick()) {
            renderActors(scene.actors(), scene.tick());
        }
        if (latest == null || !scene.items().equals(latest.items())) {
            renderItems(scene.items());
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
            renderSelection();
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
     * Update still-released holders and dispose of the pose and geometry for each withdrawn appearance.
     * @param actors confirmed actor appearances by personal view key
     * @param tick last confirmed server area step
     */
    private void renderActors(Map<Long, VisibleActor> actors, long tick) {
        figures.entrySet().removeIf(entry -> {
            if (actors.containsKey(entry.getKey())) {
                return false;
            }
            entry.getValue().holder.removeFromParent();
            return true;
        });
        actors.forEach((key, actor) -> {
            var figure = figures.computeIfAbsent(key, id -> {
                var added = new AnimatedFigure(id);
                bodies.attachChild(added.holder);
                return added;
            });
            figure.update(assets, actor, tick, sceneTime);
        });
    }

    /**
     * Replace the loose items only when their confirmed projection changes.
     * @param items confirmed items by personal view handle
     */
    private void renderItems(Map<String, VisibleItem> items) {
        groundPieces.forEach(Node::removeFromParent);
        groundPieces = items.values().stream().map(item -> {
            var model = FigureModel.piece(assets, item);
            model.setName(item.getId());
            model.setLocalTranslation((float) item.getX(), .06f, (float) -item.getY());
            bodies.attachChild(model);
            return model;
        }).toList();
    }

    /**
     * Advance each released pose from its own server sample without predicting actor positions.
     * @param time monotonic local scene time in seconds
     * @param gesture normalised fraction of the observer's preview gesture, or zero
     */
    public void animate(double time, float gesture) {
        sceneTime = time;
        figures.values().forEach(figure -> figure.pose(sceneTime, gesture));
    }

    /**
     * Mark an identified actor for display while it remains authorized.
     * @param actor exact current selection, or null when dropped
     */
    public void select(VisibleActor actor) {
        selected = PersonalViewState.selectable(actor) ? actor.getReference() : 0;
        renderSelection();
    }

    /** Reconcile the marker with the current exact identifying grant and use its latest position. */
    private void renderSelection() {
        var actor = latest == null ? null : latest.actors().get(selected);
        if (!PersonalViewState.selectable(actor) || actor.getReference() != selected) {
            selected = 0;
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
        render(Optional.empty());
        root.removeFromParent();
    }

    /** One still-released appearance with its independently replaceable geometry and timing sample. */
    private static final class AnimatedFigure {
        /** Persistent scene attachment for this personal actor key. */
        private final Node holder;
        /** Replaceable geometry for the latest authorized species, body, class and equipment. */
        private Node model;
        /** Latest confirming appearance, independent of the model geometry. */
        private VisibleActor sample;
        /** Locomotion or NPC encounter playback for this personal actor. */
        private final PhasePlayback motion = new PhasePlayback();
        /** Independent upper-body release for a personally identified player. */
        private final PhasePlayback combat = new PhasePlayback();
        /** Most recent frame's local preview gesture, or zero for an observer. */
        private float gesture;

        /**
         * Start a new personal appearance with no retained transform or phase state.
         * @param key exact recipient-specific actor key
         */
        private AnimatedFigure(long key) {
            holder = new Node("actor:" + key);
        }

        /**
         * Confirm an actor sample and apply it even if the body hierarchy changed or the observer just arrived.
         * @param assets packaged jME asset loader
         * @param actor confirmed personal projection
         * @param tick confirmed area step, including frames that omitted unchanged actors
         * @param time local scene time in seconds
         */
        private void update(AssetManager assets, VisibleActor actor, long tick, double time) {
            if (!actor.equals(sample)) {
                if (sample == null || !FigureModel.sameAppearance(sample, actor)) {
                    if (model != null) {
                        model.removeFromParent();
                    }
                    model = FigureModel.appearance(assets, actor);
                    holder.attachChild(model);
                }
                sample = actor;
                FigureModel.place(holder, actor);
            }
            long motionStep = actor.hasAnimationStartStep() ? actor.getAnimationStartStep() : -1;
            motion.confirm(actor.getAnimation(), motionStep, actor.getElapsed(), actor.getAnimationDuration(), tick, time);
            var action = actor.getGesture();
            long combatStep = actor.hasGesture() ? action.getStartStep() : -1;
            combat.confirm(action.getKind().name(), combatStep, action.getElapsed(), action.getDuration(), tick, time);
            pose(time, gesture);
        }

        /**
         * Play the currently confirmed phase in the installed geometry without sending an action or moving the actor.
         * @param time local scene time in seconds
         * @param localGesture the receiver's unsent preview gesture progress
         */
        private void pose(double time, float localGesture) {
            gesture = sample.getOwn() ? localGesture : 0;
            FigureModel.animate(model, sample, motion.age(time), combat.age(time), gesture);
        }
    }

    /** Monotonic clip age anchored to the last observed simulation phase and independent of its model. */
    private static final class PhasePlayback {
        /** Server steps are spaced at 50 ms intervals. */
        private static final double STEP_SECONDS = .05;
        /** Name of the current phase, including a legacy phase with no start step. */
        private String name;
        /** Exact start step of the current phase, or minus one when unknown. */
        private long startStep = -1;
        /** Confirmed total clip duration, with zero used for recurring motion. */
        private double duration;
        /** Phase age at the last render-time anchor. */
        private double anchorAge;
        /** Local render time of the current anchor. */
        private double anchorTime;

        /** Start without a confirmed phase or render-time anchor. */
        private PhasePlayback() { }

        /**
         * Install a different confirmed phase or move the current anchor forward to a more recent server sample.
         * @param phase confirmed phase name
         * @param start phase start in 50 ms area steps, or minus one when absent
         * @param elapsed age transmitted with the actor in seconds
         * @param limit positive clip duration or zero for periodic motion
         * @param tick most recent confirmed area step
         * @param time local scene time in seconds
         */
        private void confirm(String phase, long start, double elapsed, double limit, long tick, double time) {
            double confirmed = start >= 0 && tick > start ? Math.max(elapsed, (tick - start) * STEP_SECONDS) : elapsed;
            if (limit > 0) {
                confirmed = Math.min(confirmed, limit);
            }
            if (!phase.equals(name) || start != startStep || confirmed > age(time)) {
                name = phase;
                startStep = start;
                anchorAge = confirmed;
                anchorTime = time;
            }
            duration = limit;
        }

        /**
         * Advance from the sample and hold at the end of one-shot clips until a new grant arrives.
         * @param time local scene time in seconds
         * @return presentation age in seconds for the current phase only
         */
        private double age(double time) {
            double age = anchorAge + Math.max(0, time - anchorTime);
            return duration > 0 ? Math.min(age, duration) : age;
        }
    }
}
