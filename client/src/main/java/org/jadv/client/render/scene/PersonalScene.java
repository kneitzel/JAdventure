package org.jadv.client.render.scene;

import com.jme3.asset.AssetManager;
import com.jme3.bounding.BoundingSphere;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.scene.VertexBuffer;
import com.jme3.util.BufferUtils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.asset.TerrainImages;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.equipment.Outfit;
import org.jadv.client.render.model.AnimalRig;
import org.jadv.client.render.model.Dragon;
import org.jadv.client.render.model.GeometryDetail;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.quality.AnimationQuality;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.client.render.quality.PoseTiming;
import org.jadv.client.render.terrain.GroundTextures;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.session.facade.WorldVisit;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Scenery;
import org.jadv.protocol.terrain.Surface;

/** Render-thread projection of the current visit. Never consumes wire deltas or holds a private frame. */
public final class PersonalScene implements AutoCloseable {
    /** Side of each terrain mesh in metres. */
    private static final int BLOCK = 8;
    /** Loose radius around a ground anchor, including wings, weapons and elevated effects. */
    private static final float POSE_RADIUS = 6;
    /** Time source for the view's scheduling, independent of server progress. */
    private final LongSupplier nanoTime;
    /** Time and state associated only with visible observations in this rendered view. */
    private final PoseTiming poses = new PoseTiming();
    /** Reused conservative bound for evaluating the current camera before sampling. */
    private final BoundingSphere poseBounds = new BoundingSphere(POSE_RADIUS, new Vector3f());
    /** Samples actually evaluated since creating this scene. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private long poseCount;
    /** Frames for which this scene reached the engine's render callback. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private long frameCount;
    /** Track only active clip and rig work for the current render. */
    private boolean timing;
    /** Total wall time to evaluate chosen poses, before render submission. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private long poseNanos;
    /** Whether the optional diagnosis needs actual renderer-path facts. */
    private boolean diagnose;
    /** Viewport rigs whose skinning path is being observed in this frame. */
    private final java.util.Set<GeometryDetail> timedBodies = new java.util.HashSet<>();
    /** Revision of newly loaded authorised models, excluding their cost from adjustment. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private long loads;
    /** Active pose cadence, independent of mesh detail. */
    @lombok.Setter
    @lombok.experimental.Accessors(fluent = true)
    private AnimationQuality animationQuality = AnimationQuality.BALANCED;
    /** Renderer to unregister from on shutdown. */
    private final RenderManager manager;
    /** Complete world layer between the meadow and the GUI. */
    private final Node stage = new Node("Aufenthalt");
    /** Reusable local instance with its own pose, independent of the picker. */
    private Human human;
    /** The artwork associated with the current local character. */
    private BodyForm form = BodyForm.HUMAN_MALE;
    /** Undyed base tunic of the reusable player, restored when leaving the meadow. */
    private ColorRGBA originalTunic;
    /** Local profile colours apply to this visit only, never inferred from an account name. */
    private boolean meadow;
    /** Reviewed asset cache, also used to instantiate other observed humans. */
    private final Models models;
    /** Manual model choice for this view. */
    @lombok.Setter
    @lombok.experimental.Accessors(fluent = true)
    private ModelQuality quality = ModelQuality.BALANCED;
    /** Common prototypes for loose and held items. */
    private final Gear gear;
    /** Independent animated bodies keyed by temporary observation. */
    private final Map<String, Human> people = new HashMap<>();
    /** Last released appearance for each visible person. */
    private final Map<String, BodyForm> appearances = new HashMap<>();
    /** Wing rigs and their attached effects are discarded with the observation. */
    private final Map<String, Dragon> dragons = new HashMap<>();
    /** Resident animal rigs that belong to a continuous personal observation. */
    private final Map<String, AnimalRig> animals = new HashMap<>();
    /** Last released animal appearance, including neutral fallback observations. */
    private final Map<String, AnimalAppearance> animalLooks = new HashMap<>();
    /** Appearance of each loose item currently drawn. */
    private final Map<String, GroundAppearance> loose = new HashMap<>();
    /** @param type confirmed item type
     * @param grade optional reported base grade for a model trial */
    private record GroundAppearance(String type, ItemGrade grade) {}
    /** One shared vertex colour material for procedural geometry. */
    private final Material paint;
    /** Actor token without identity or interaction rights. */
    private final Mesh actorToken = Shapes.token(.25f, 1.06f, 0x57e8de);
    /** Ground-level replacement when a recognized animal renderer is unavailable. */
    private final Mesh animalToken = Shapes.token(.20f, .32f, 0x57e8de);
    /** Smaller amber token for released ground positions. */
    private final Mesh itemToken = Shapes.token(.18f, .43f, 0xffc054);
    /** Original ground-only blossom geometry. */
    private final Mesh flowerMesh=Shapes.flower();
    /** Visit-local keys, separated by kind. Never keyed by a public name. */
    private final Map<String, Spatial> tokens = new HashMap<>();
    /** One gold destination ring, independent of terrain and route knowledge. */
    private Geometry goal;
    /** One cyan ring outside the player's gold rim, also visible on overlapping actors. */
    private Geometry choice;
    /** Red ground markers bound to personally recognized hostile observations. */
    private final Map<String,Geometry> hostileRings=new HashMap<>();
    /** Shared ring geometry outside the personal selection ring. */
    private final Mesh hostileRing=Shapes.ring(.71f,.79f,0xf65b5b);
    /** Personal quest needs use an outside ring distinct from hostility and selection. */
    private final Map<String,Geometry> questRings=new HashMap<>();
    private final Mesh questRing=Shapes.ring(.89f,.97f,0xffd12e);
    /** Confirmed player and sole marker. */
    private final Node player = new Node("Spielfigur");
    /** Current display only, discarded on withdrawal. */
    private Patch patch;
    /** Released geometry in the current camera footprint. */
    private final Node floor = new Node("Boden");
    /** Meshes by south-west patch index, including null for a completely dark block. */
    private final Map<Integer, Geometry> batches = new HashMap<>();
    /** Optional opaque texture layer beside each cached terrain batch. */
    private final Map<Integer, Node> textured = new HashMap<>();
    /** Material reuse for the current ordinary display. */
    private final GroundTextures terrainTextures;
    /** Currently released edge models in the same viewport as terrain and actors. */
    private final WallScene walls;
    /** Images installed for the last rendered release. */
    private Map<Character, TerrainImages.Sample> images = Map.of();
    /** Only the current visit's confirmed definitions. */
    private Map<Character, Surface> definitions = Map.of();
    /** Active character until withdrawal. */
    private UUID owner;
    /** Last projected sequence, used to reject older releases within this visit. */
    private long sequence;
    /** Disabled between visits and removed permanently on close. */
    private ViewPort view;
    /** Inform the GUI if the local scene could not be prepared. */
    @lombok.Getter
    private boolean unavailable;

    /**
     * Decode the reviewed model and load materials before the window accepts input.
     * @param assets local game class path
     * @param manager renderer owning the game window
     */
    public PersonalScene(AssetManager assets, RenderManager manager) {
        this(new Models(assets), manager);
    }

    /** Prepare the current artwork before accepting the next frame.
     * @param models per-window artwork
     * @param manager renderer owning the view
     */
    public PersonalScene(Models models, RenderManager manager) {
        this(models, manager, System::nanoTime);
    }

    /** Prepare a world with a controllable scheduling clock.
     * @param models per-window artwork
     * @param manager renderer owning the view
     * @param nanoTime monotonic clock returning nanoseconds
     */
    public PersonalScene(Models models, RenderManager manager, LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        var assets = models.assets();
        terrainTextures = new GroundTextures(assets);
        walls = new WallScene(assets);
        this.manager = manager;
        this.models = models;
        Gear library = null;
        Human loaded = null;
        Material material = null;
        try {
            library = Gear.load(models);
            loaded = Human.load(models, library);
            material = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
            material.setBoolean("VertexColor", true);
            material.getAdditionalRenderState().setFaceCullMode(RenderState.FaceCullMode.Off);
        } catch (IOException | RuntimeException error) {
            unavailable = true;
            System.err.println("Weltansicht nicht verfügbar: Lokales Modell oder Material fehlt.");
        }
        gear = library;
        human = loaded;
        originalTunic = loaded == null ? null : loaded.clothes().tunic().getParamValue("BaseColor");
        paint = material;
        if (unavailable) return;
        goal = shape("Zielpunkt", Shapes.ring(.68f, .77f, 0xffcd46));
        choice = shape("Auswahl", Shapes.ring(.53f, .61f, 0x8cffff));
        player.attachChild(human.model());
        player.attachChild(shape("Standort", Shapes.halo()));
        Human.illuminate(stage);
        var camera = new Camera(1, 1);
        camera.setParallelProjection(true);
        view = manager.createMainView("Aufenthalt", camera);
        view.setEnabled(false);
        view.setBackgroundColor(ColorRGBA.fromRGBA255(TerrainTile.DARK >> 16, TerrainTile.DARK >> 8 & 255,
                TerrainTile.DARK & 255, 255));
        view.setClearFlags(true, true, false);
        view.attachScene(stage);
    }

    /**
     * Draw a complete personal release. The session hides this scene before a gap or visit change.
     * @param pixelsX framebuffer width
     * @param pixelsY framebuffer height
     * @param hero admitted character
     * @param play validated, reconstructed view for this visit
     * @param rig prepared camera and absolute viewport in design units
     * @param current filtered camera window, also used by the exploration tool
     * @param surfaces approved definitions of this visit
     */
    public void show(int pixelsX, int pixelsY, Hero hero, Play play, CameraRig rig, Patch current,
              Map<Character, Surface> surfaces) {
        var actors = play == null || play.frame() == null ? List.<Actor>of() : play.frame().actors();
        show(pixelsX, pixelsY, hero, play, rig, current, surfaces, actors, null, "");
    }

    /** Draw a complete local release using profile colours for both players.
     * @param width framebuffer width
     * @param height framebuffer height
     * @param hero local profile
     * @param play validated meadow projection
     * @param camera prepared camera
     * @param actors display poses in this release's order
     * @param goal clicked or confirmed destination or null
     */
    public void showMeadow(int width, int height, Hero hero, Play play, CameraRig camera, List<Actor> actors, Point goal) {
        render(width, height, new Sample(hero, play, camera, play == null ? null : play.patch(), Map.of(), Map.of(),
                actors, goal, "", true));
    }

    /**
     * Draw one sample of the validated personal view. The camera, poses and
     * click feedback can change on every render between successive releases.
     * @param pixelsX framebuffer width
     * @param pixelsY framebuffer height
     * @param hero admitted character
     * @param play current validated personal projection
     * @param rig prepared camera and absolute viewport in design units
     * @param current filtered camera window
     * @param surfaces approved definitions of this visit
     * @param actors display poses in this release's order
     * @param destination clicked or confirmed endpoint in metres, null to clear
     * @param selected current actor key, empty for no selection
     */
    public void show(int pixelsX, int pixelsY, Hero hero, Play play, CameraRig rig, Patch current,
              Map<Character, Surface> surfaces, List<Actor> actors, Point destination, String selected) {
        show(pixelsX, pixelsY, hero, play, rig, current, surfaces, Map.of(), actors, destination, selected);
    }

    /** Render confirmed live texture samples without exposing them to the exploration tool.
     * @param pixelsX framebuffer width
     * @param pixelsY framebuffer height
     * @param hero admitted character
     * @param play current validated personal projection
     * @param rig prepared camera
     * @param current authorised local window
     * @param surfaces approved descriptions
     * @param images verified images with current display permission
     * @param actors display poses in this release's order
     * @param destination validated endpoint or null
     * @param selected current actor key, empty when absent
     */
    public void show(int pixelsX, int pixelsY, Hero hero, Play play, CameraRig rig, Patch current,
              Map<Character, Surface> surfaces, Map<Character, TerrainImages.Sample> images, List<Actor> actors,
              Point destination, String selected) {
        render(pixelsX, pixelsY, new Sample(hero, play, rig, current, surfaces, images, actors, destination, selected, false));
    }

    /** One coherent set of poses and markers for a specific visit and camera.
     * @param hero current character
     * @param play validated projection
     * @param rig prepared camera
     * @param current authorised terrain
     * @param surfaces approved surface definitions
     * @param images live authorised images for normal gameplay
     * @param actors ordered poses
     * @param destination endpoint in metres or null
     * @param selected actor key or empty
     * @param local true only for the two local meadow profiles
     */
    private record Sample(Hero hero, Play play, CameraRig rig, Patch current, Map<Character, Surface> surfaces,
                          Map<Character, TerrainImages.Sample> images,
                          List<Actor> actors, Point destination, String selected, boolean local) {}

    /** Share terrain, equipment and animation between local and account visits.
     * @param pixelsX framebuffer width
     * @param pixelsY framebuffer height
     * @param sample current release with permitted overlays
     */
    private void render(int pixelsX, int pixelsY, Sample sample) {
        var hero = sample.hero();
        var play = sample.play();
        var actors = sample.actors();
        if (view == null) return;
        if (pixelsX <= 0 || pixelsY <= 0 || hero == null || play == null || play.frame() == null) {
            hide();
            return;
        }
        if (meadow != sample.local() || !hero.id().equals(owner)) hide();
        meadow = sample.local();
        if (view.isEnabled() && sequence > play.sequence()) return;
        Actor self = WorldVisit.self(hero, play);
        if (self == null || actors.size() != play.frame().actors().size()) {
            hide();
            return;
        }
        for (int i = 0; i < actors.size(); i++) {
            var actor = actors.get(i);
            var approved = play.frame().actors().get(i);
            if (actor.observation() != approved.observation() || actor.reference() != approved.reference()
                    || !actor.name().equals(approved.name()) || actor.form() != approved.form()
                    || !actor.vocation().equals(approved.vocation()) || actor.animal()!=approved.animal()
                    || actor.attitude()!=approved.attitude() || !Objects.equals(actor.inspection(),approved.inspection())) {
                hide();
                return;
            }
            if (actor.observation() == 0) self = actor;
        }
        select(hero.form());
        human.classMark(hero.vocation());
        sample.rig().apply(view.getCamera(), pixelsX, pixelsY);
        ground(sample.rig(), sample.current(), sample.surfaces(), sample.images());
        walls.show(stage,sample.current(),sample.rig(),new Point(self.x(),self.y()),sample.surfaces());
        if (!view.isEnabled() || sequence != play.sequence()) observations(play.frame());
        owner = hero.id();
        sequence = play.sequence();
        float x = (float) self.x();
        float z = (float) -self.y();
        player.setLocalTranslation(x, 0, z);
        player.setLocalRotation(facing(self, true));
        if (player.getParent() == null) stage.attachChild(player);
        long now = nanoTime.getAsLong();
        var centre = sample.rig().centre();
        if (visibleForPose(self, player)) {
            observe(human.detail());
            if (poses.due(self, self.action(), 60, true, now)) sample(human, self);
        }
        float humanPixels = ModelQuality.projected(view.getCamera(), Human.HEIGHT_METRES);
        float dragonPixels = ModelQuality.projected(view.getCamera(), Dragon.HEIGHT_METRES);
        Point target = null;
        for (var actor : actors) {
            String key = actor.key();
            if (actor.observation() != 0) {
                var body = tokens.get(key);
                body.setLocalTranslation((float) actor.x(), 0, (float) -actor.y());
                var enemy=hostileRings.get(key);
                var needed=questRings.get(key);
                if (enemy!=null) mark(enemy,new Point(actor.x(),actor.y()));
                if (needed!=null) mark(needed,new Point(actor.x(),actor.y()));
                var person = people.get(key);
                var dragon = dragons.get(key);
                var animal=animals.get(key);
                if (animal!=null) {
                    body.setLocalRotation(AnimalRig.facing(actor));
                    if (visibleForPose(actor,body)) {
                        boolean selected=key.equals(sample.selected()) && actor.reference()>0;
                        double east=actor.x()-centre.x();
                        double north=actor.y()-centre.y();
                        sampleAnimal(actor,animal,east*east+north*north,selected,now);
                    }
                } else if (person != null || dragon != null) {
                    body.setLocalRotation(facing(actor, person != null));
                    if (visibleForPose(actor, body)) {
                        boolean selected = key.equals(sample.selected()) && actor.reference() > 0;
                        double east = actor.x() - centre.x();
                        double north = actor.y() - centre.y();
                        animate(actor, person, dragon, selected, east * east + north * north,
                                person == null ? dragonPixels : humanPixels, now);
                    }
                }
            }
            if (key.equals(sample.selected()) && (actor == self || actor.reference() > 0)) {
                target = new Point(actor.x(), actor.y());
            }
        }
        mark(choice, target);
        mark(goal, sample.destination());
        view.setEnabled(true);
    }

    /** Keep confirmed human corpses on the ground until a later release restores life.
     * @param actor confirmed personal or observed body
     * @param humanoid whether this shape uses the human rig
     * @return heading with the death rotation only when applicable
     */
    private static Quaternion facing(Actor actor, boolean humanoid) {
        var heading = new Quaternion().fromAngleAxis((float) Math.toRadians(actor.heading()), Vector3f.UNIT_Y);
        if (humanoid && "dead".equals(actor.action())) {
            heading.multLocal(new Quaternion().fromAngleAxis(com.jme3.math.FastMath.HALF_PI, Vector3f.UNIT_X));
        }
        return heading;
    }

    /** Test a loose envelope against this frame's camera. Hidden actors lose their sampling history.
     * @param actor current released display position
     * @param body visually released scene node
     * @return whether the body might contribute to the view
     */
    private boolean visibleForPose(Actor actor, Spatial body) {
        boolean visible = false;
        if (body.getCullHint() != Spatial.CullHint.Always) {
            var camera = view.getCamera();
            poseBounds.getCenter().set((float) actor.x(), 2, (float) -actor.y());
            int planes = camera.getPlaneState();
            camera.setPlaneState(0);
            visible = camera.contains(poseBounds) != Camera.FrustumIntersect.Outside;
            camera.setPlaneState(planes);
        }
        if (!visible) poses.forget(actor.key());
        return visible;
    }

    /** Keep pose, geometry and warning choices independent for one visible body.
     * @param actor current released phase
     * @param person human body or null for a dragon
     * @param dragon dragon body or null for a human
     * @param selected whether this view owns a current target reference
     * @param distance squared distance from the view anchor
     * @param projected nominal height in physical pixels
     * @param now monotonic render time
     */
    private void animate(Actor actor, Human person, Dragon dragon, boolean selected,
                         double distance, float projected, long now) {
        String action = actor.action();
        boolean bite = dragon != null && Dragon.biting(actor);
        boolean warning = dragon != null && (bite || action.equals("fire") || action.equals("land"));
        boolean important = selected || warning;
        int rate = animationQuality.rate(distance, important);
        if (person != null) {
            person.detail().choose(quality, projected, selected);
            observe(person.detail());
            if (poses.due(actor, action, rate, important, now)) sample(person, actor);
        } else {
            dragon.figure().detail().choose(quality, projected, selected);
            observe(dragon.figure().detail());
            dragon.present(actor);
            if (poses.due(actor, bite ? "bite" : action, rate, important, now)) {
                long started = timing ? System.nanoTime() : 0;
                dragon.seek(actor);
                var clockOwner = dragon.figure().clock().getSpatial();
                applyPose(clockOwner);
                var skinOwner = dragon.figure().skin().getSpatial();
                if (skinOwner != clockOwner) skinOwner.updateLogicalState(0);
                if (timing) poseNanos += System.nanoTime() - started;
            }
        }
    }

    /** Evaluate only the confirmed animal phase, using the same visibility sampling as other rigs.
     * @param actor currently released pose
     * @param animal current observation's rig
     * @param distance squared distance from the view anchor
     * @param selected whether this view owns the selected reference
     * @param now monotonic render time
     */
    private void sampleAnimal(Actor actor,AnimalRig animal,double distance,boolean selected,long now) {
        String action=actor.action();
        boolean important=selected || action.equals("attack") || action.equals("hit") || action.equals("death");
        if (!poses.due(actor,action,animationQuality.rate(distance,important),important,now)) return;
        long started=timing?System.nanoTime():0;
        animal.seek(actor);
        var clockOwner=animal.clock().getSpatial();
        applyPose(clockOwner);
        var skinOwner=animal.skin().getSpatial();
        if (skinOwner!=clockOwner) skinOwner.updateLogicalState(0);
        if (timing) poseNanos+=System.nanoTime()-started;
    }

    /** Evaluate one human pose and measure only its active work.
     * @param person independently owned displayed rig
     * @param actor current approved sample
     */
    private void sample(Human person, Actor actor) {
        long started = timing ? System.nanoTime() : 0;
        person.pose(actor);
        applyPose(person.clock().getSpatial());
        if (timing) poseNanos += System.nanoTime() - started;
    }

    /** Begin a measurement frame independently of the animation clock.
     * @param enabled whether control or diagnostics needs active measurements
     * @param report whether the optional panel needs renderer-path observations
     */
    public void measure(boolean enabled, boolean report) {
        timing = enabled;
        diagnose = report;
        poseNanos = 0;
        timedBodies.clear();
    }

    /** Observe only visible rigs when the diagnostic tool requested their path.
     * @param detail existing body bound to one approved observation
     */
    private void observe(GeometryDetail detail) {
        if (!diagnose) return;
        detail.observeSkinning();
        timedBodies.add(detail);
    }

    /** @return whether an authorised world could be drawn this frame */
    public boolean visible() { return view != null && view.isEnabled(); }

    /** Report the engine's active path for viewport rigs after rendering.
     * @return hardware, software or unavailable status
     */
    public String skinning() {
        if (!visible()) return "unbekannt";
        boolean hardware = false;
        for (var body : timedBodies) {
            var result = body.hardwareSkinning();
            if (Boolean.FALSE.equals(result)) return "Software aktiv";
            hardware |= Boolean.TRUE.equals(result);
        }
        return hardware ? "Hardware" : "unbekannt";
    }

    /** Evaluate animation, grip corrections and skinning controls exactly once for this sample.
     * @param model spatial owning the animation control for this body
     */
    private void applyPose(Spatial model) {
        model.updateLogicalState(0);
        poseCount++;
    }

    /**
     * Move one marker without adding any geometry between the actor and the point.
     * @param marker reusable ring
     * @param point current world point, null to remove
     */
    private void mark(Geometry marker, Point point) {
        if (point == null) {
            marker.removeFromParent();
            return;
        }
        marker.setLocalTranslation((float) point.x(), 0, (float) -point.y());
        if (marker.getParent() == null) stage.attachChild(marker);
    }

    /**
     * Intersect the actual ground footprint with the authorised window. Include two extra metres
     * on the south side because raised geometry can project north into the viewport at 48 degrees.
     * @param rig current camera
     * @param current display after any correction or eviction
     * @param surfaces loaded definitions
     * @param permittedImages live samples validated against the latest release
     */
    private void ground(CameraRig rig, Patch current, Map<Character, Surface> surfaces,
                        Map<Character, TerrainImages.Sample> permittedImages) {
        if (current == null || patch == null || current.left() != patch.left() || current.top() != patch.top()
                || !definitions.equals(surfaces) || !images.equals(permittedImages)) {
            floor.detachAllChildren();
            batches.clear();
            textured.clear();
            definitions = current == null ? Map.of() : Map.copyOf(surfaces);
            images = current == null ? Map.of() : Map.copyOf(permittedImages);
            terrainTextures.retain(images);
        }
        if (current == null) {
            floor.removeFromParent();
            patch = null;
            return;
        }
        var box = rig.box();
        var sw = rig.ground(box.x(), box.y() + box.height());
        var ne = rig.ground(box.x() + box.width(), box.y());
        int west = Math.max(0, (int) Math.floor(sw.x()) - current.left()) / BLOCK * BLOCK;
        int south = Math.max(0, (int) Math.floor(sw.y()) - 2 - current.top()) / BLOCK * BLOCK;
        int east = Math.min(Patch.SIDE, (int) Math.ceil(ne.x()) - current.left());
        int north = Math.min(Patch.SIDE, (int) Math.ceil(ne.y()) - current.top());
        boolean updated = !current.equals(patch);
        batches.entrySet().removeIf(entry -> {
            int start = entry.getKey();
            int x = start % Patch.SIDE, y = start / Patch.SIDE;
            boolean outside = x < west || x >= east || y < south || y >= north;
            if (!outside && (!updated || !changed(current, start))) return false;
            if (entry.getValue() != null) entry.getValue().removeFromParent();
            var layer = textured.remove(start);
            if (layer != null) layer.removeFromParent();
            return true;
        });
        patch = current;
        for (int y = south; y < north; y += BLOCK) {
            for (int x = west; x < east; x += BLOCK) {
                int start = y * Patch.SIDE + x;
                if (batches.containsKey(start)) continue;
                var mesh = Shapes.land(current, start, definitions);
                var geometry = mesh == null ? null : shape("Feld " + start, mesh);
                batches.put(start, geometry);
                if (geometry != null) floor.attachChild(geometry);
                var layer = terrainTextures.layer(current, start, BLOCK, images);
                if (layer != null) {
                    textured.put(start, layer);
                    floor.attachChild(layer);
                }
            }
        }
        if (floor.getQuantity() == 0) floor.removeFromParent();
        else if (floor.getParent() == null) stage.attachChild(floor);
    }

    /**
     * Compare the complete block including withdrawals and memory transitions at the same origin.
     * @param current replacement projection
     * @param start index of the first field
     * @return whether the cached mesh must be replaced
     */
    private boolean changed(Patch current, int start) {
        for (int row = 0; row < BLOCK; row++) {
            for (int col = 0; col < BLOCK; col++) {
                int i = start + row * Patch.SIDE + col;
                if (patch.cells().charAt(i) != current.cells().charAt(i)
                        || patch.remembered(i) != current.remembered(i)) return true;
            }
        }
        return false;
    }

    /**
     * Retain only observations in this release. The carried inventory and target never enter the scene.
     * @param frame complete projection
     */
    private void observations(Frame frame) {
        var retained = new HashSet<String>();
        var hostile=new HashSet<String>();
        var suppliers=new HashSet<String>();
        for (Actor actor : frame.actors()) {
            if (actor.observation() == 0) {
                if (meadow && !view.isEnabled()) dye(human, actor.name());
                retained.add(actor.key());
                if (human.clothes().wear(Outfit.confirmed(actor, frame))) poses.forget(actor.key());
                continue;
            }
            String key = actor.key();
            retained.add(key);
            if (actor.reference()>0 && actor.attitude()<0) {
                hostile.add(key);
                hostileRings.computeIfAbsent(key,id->shape("Feindring "+id,hostileRing));
            }
            if (actor.questSupplier()) {
                suppliers.add(key);
                questRings.computeIfAbsent(key,id->shape("Questring "+id,questRing));
            }
            if (actor.animal()!=null) {
                if (animalLooks.put(key,actor.animal())!=actor.animal()) {
                    clearActorShape(key);
                    loadAnimal(key,actor.animal());
                }
                continue;
            }
            if (animalLooks.remove(key)!=null) clearActorShape(key);
            if (Dragon.visible(actor)) {
                dragons.computeIfAbsent(key, this::dragon);
            } else if (Human.visible(actor)) {
                BodyForm look = actor.form();
                if (look == null) look = actor.name().startsWith("Ork · ") ? BodyForm.ORC_MALE : BodyForm.HUMAN_MALE;
                if (appearances.put(key, look) != look) {
                    var previous = tokens.remove(key);
                    if (previous != null) previous.removeFromParent();
                    people.put(key, person(key, actor.name(), look));
                    poses.forget(key);
                }
                var person = people.get(key);
                person.classMark(actor.vocation());
                if (person.clothes().wear(Outfit.confirmed(actor, frame))) poses.forget(key);
            } else {
                tokens.computeIfAbsent(key, id -> attach(shape(id, actorToken)));
            }
        }
        frame.ground().forEach((id, point) -> {
            String key = "ground:" + id;
            retained.add(key);
            String type = frame.types().getOrDefault(id, "outline");
            var grade = Actor.GRADE_MODELS.contains(type) ? frame.groundGrades().get(id) : null;
            var appearance = new GroundAppearance(type, grade);
            if (!appearance.equals(loose.put(key, appearance))) {
                var previous = tokens.remove(key);
                if (previous != null) previous.removeFromParent();
                var root = new Node(key);
                var kind = Gear.Type.resolve(type);
                var model=kind==null?null:gear.loose(kind,grade);
                root.attachChild(model!=null?model:org.jadv.protocol.model.QuestFlower.TYPE.equals(type)
                        ?shape("Persönliche Blume",flowerMesh):shape("Fund",itemToken));
                tokens.put(key, attach(root));
            }
            tokens.get(key).setLocalTranslation((float) point.x(), 0, (float) -point.y());
        });
        poses.retain(retained);
        people.keySet().retainAll(retained);
        appearances.keySet().retainAll(retained);
        dragons.keySet().retainAll(retained);
        animals.keySet().retainAll(retained);
        animalLooks.keySet().retainAll(retained);
        loose.keySet().retainAll(retained);
        hostileRings.entrySet().removeIf(entry->{
            if (hostile.contains(entry.getKey())) return false;
            entry.getValue().removeFromParent();
            return true;
        });
        questRings.entrySet().removeIf(entry->{
            if (suppliers.contains(entry.getKey())) return false;
            entry.getValue().removeFromParent();
            return true;
        });
        tokens.entrySet().removeIf(entry -> {
            if (retained.contains(entry.getKey())) return false;
            entry.getValue().removeFromParent();
            return true;
        });
    }

    /** @param key observation whose approved display family changed */
    private void clearActorShape(String key) {
        var previous=tokens.remove(key);
        if (previous!=null) previous.removeFromParent();
        people.remove(key);
        appearances.remove(key);
        dragons.remove(key);
        animals.remove(key);
        poses.forget(key);
    }

    /** Keep a neutral selectable silhouette if the approved packaged rig cannot be used.
     * @param key temporary observation
     * @param family currently released artwork
     */
    private void loadAnimal(String key,AnimalAppearance family) {
        try {
            loads++;
            var animal=AnimalRig.load(models,family);
            animals.put(key,animal);
            register(key,animal.model());
        } catch (IOException | RuntimeException error) {
            register(key,shape(key,animalToken));
        }
    }

    /** @return an update hint while a visible animal is rendered with the neutral replacement */
    public String animalNotice() {
        return animalLooks.size()==animals.size()?"":"Tiermodell fehlt. Bitte aktualisiere das Spielpaket.";
    }

    /** Attach a dragon without transferring a previous observation's phase.
     * @param key temporary observation
     * @return independent animation state on the active scene
     * @throws IllegalStateException for incompatible local art
     */
    private Dragon dragon(String key) {
        try {
            loads++;
            var next = Dragon.load(models);
            register(key, next.model());
            return next;
        } catch (IOException error) {
            throw new IllegalStateException("Drachenmodell nicht verfügbar", error);
        }
    }

    /** Apply the meadow's original green (#20874c) or plum (#b14168) in linear RGB.
     * A local colour or texture on this tunic takes precedence, even under armour.
     * @param body freshly dressed human
     * @param profile validated local name
     */
    private void dye(Human body, String profile) {
        var tunic = body.clothes().tunic();
        if (models.recoloured(body.art(), tunic) || tunic.getParam("BaseColorMap") != null) return;
        tunic.setColor("BaseColor", profile.equals("Robin")
                ? new ColorRGBA(.014444f, .242281f, .072272f, 1)
                : new ColorRGBA(.439657f, .052861f, .138432f, 1));
    }

    /** Bind an independent rig to a freshly released identity.
     * @param key temporary observation
     * @param name displayed name, used for colour only in the meadow
     * @param look released or species-default form
     * @return dressed instance
     * @throws IllegalStateException if the previously verified model cannot be loaded
     */
    private Human person(String key, String name, BodyForm look) {
        try {
            loads++;
            var next = Human.load(models, gear, look);
            if (meadow) dye(next, name);
            register(key, next.model());
            return next;
        } catch (IOException error) {
            throw new IllegalStateException("Menschenmodell nicht verfügbar", error);
        }
    }

    /** Replace the local body after a character change, preserving the world marker.
     * @param look confirmed appearance from the private roster
     */
    private void select(BodyForm look) {
        if (look == form) return;
        try {
            loads++;
            var next = Human.load(models, gear, look);
            human.model().removeFromParent();
            human = next;
            form = look;
            originalTunic = next.clothes().tunic().getParamValue("BaseColor");
            player.attachChildAt(next.model(), 0);
            poses.clear();
        } catch (IOException error) {
            throw new IllegalStateException("Körperform nicht verfügbar", error);
        }
    }

    /** Associate an animated root with this sighting for placement and withdrawal.
     * @param key temporary observation
     * @param model independent character
     */
    private void register(String key, Spatial model) {
        model.setName(key);
        tokens.put(key, attach(model));
    }

    /** Register an observation on the active scene.
     * @param object freshly instantiated body or loose offer
     * @return the same instance
     */
    private Spatial attach(Spatial object) {
        stage.attachChild(object);
        return object;
    }

    /**
     * Apply the shared material without additional asset requests.
     * @param name local identifier
     * @param mesh prepared triangles
     * @return detached geometry
     */
    private Geometry shape(String name, Mesh mesh) {
        var geometry = new Geometry(name, mesh);
        geometry.setMaterial(paint);
        return geometry;
    }

    /**
     * Rebuild moving scene transforms without calling the skeletal controls again.
     */
    public void update() {
        if (view == null || !view.isEnabled()) return;
        stage.updateGeometricState();
    }

    /** Count a rendered world frame independently of the number of sampled bodies. */
    public void rendered() {
        if (view != null && view.isEnabled()) frameCount++;
    }

    /** Withdraw every visible object immediately, including cached observation handles and terrain. */
    public void hide() {
        if (view == null || !view.isEnabled()) return;
        view.setEnabled(false);
        stage.detachAllChildren();
        human.clock().removeCurrentAction();
        poses.clear();
        human.clothes().wear(Outfit.BASE);
        human.classMark("");
        if (meadow) human.clothes().tunic().setColor("BaseColor", originalTunic);
        meadow = false;
        tokens.clear();
        people.clear();
        appearances.clear();
        dragons.clear();
        animals.clear();
        animalLooks.clear();
        hostileRings.clear();
        questRings.clear();
        loose.clear();
        owner = null;
        patch = null;
        floor.detachAllChildren();
        walls.clear();
        batches.clear();
        textured.clear();
        images = Map.of();
        terrainTextures.retain(images);
        definitions = Map.of();
        sequence = 0;
    }

    /** Permanently release the extra main view. */
    @Override public void close() {
        hide();
        if (view != null) manager.removeMainView(view);
        view = null;
    }

    /** Small, flat-shaded batches in world metres. */
    @lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
    private static final class Shapes {
        /** Triangle corners. */
        private final ArrayList<Vector3f> points = new ArrayList<>();
        /** Per-corner display colours. */
        private final ArrayList<ColorRGBA> colours = new ArrayList<>();

        /**
         * Append a triangle with baked light.
         * @param rgb display colour
         * @param light shade factor
         * @param a first corner
         * @param b second corner
         * @param c third corner
         */
        private void face(int rgb, float light, Vector3f a, Vector3f b, Vector3f c) {
            var shade = new ColorRGBA((rgb >> 16) * light / 255, (rgb >> 8 & 255) * light / 255,
                    (rgb & 255) * light / 255, 1);
            points.add(a);
            points.add(b);
            points.add(c);
            colours.add(shade);
            colours.add(shade);
            colours.add(shade);
        }

        /** Upload the collected vertices and colours together.
         * @return one mesh for the entire batch
         */
        private Mesh mesh() {
            var mesh = new Mesh();
            mesh.setBuffer(VertexBuffer.Type.Position, 3, BufferUtils.createFloatBuffer(points.toArray(Vector3f[]::new)));
            mesh.setBuffer(VertexBuffer.Type.Color, 4, BufferUtils.createFloatBuffer(colours.toArray(ColorRGBA[]::new)));
            mesh.updateBound();
            return mesh;
        }

        /**
         * Draw a contact shadow with a narrow rim.
         * @param radius footprint radius
         * @param colour rim colour
         * @param sides angular resolution
         */
        private void foot(float radius, int colour, int sides) {
            var centre = new Vector3f(0, .012f, 0);
            for (int i = 0; i < sides; i++) {
                float a = FastMath.TWO_PI * i / sides;
                float b = FastMath.TWO_PI * (i + 1) / sides;
                var left = new Vector3f(FastMath.cos(a), 0, FastMath.sin(a)).multLocal(radius);
                var right = new Vector3f(FastMath.cos(b), 0, FastMath.sin(b)).multLocal(radius);
                var inner = centre.add(left.mult(.91f));
                var next = centre.add(right.mult(.91f));
                face(0x294646, 1, centre, inner, next);
                face(colour, 1, inner, centre.add(left), centre.add(right));
                face(colour, 1, inner, centre.add(right), next);
            }
        }

        /**
         * Leave the centre open to preserve the terrain, tokens and player marker.
         * @param inner inner radius in metres
         * @param outer outer radius in metres
         * @param colour display colour
         * @return one flat ring just above the ground
         */
        static Mesh ring(float inner, float outer, int colour) {
            var shapes = new Shapes();
            var centre = new Vector3f(0, .03f, 0);
            var a = centre.add(inner, 0, 0);
            var b = centre.add(outer, 0, 0);
            for (int i = 1; i <= 48; i++) {
                float angle = FastMath.TWO_PI * i / 48;
                var direction = new Vector3f(FastMath.cos(angle), 0, FastMath.sin(angle));
                var c = centre.add(direction.mult(inner));
                var d = centre.add(direction.mult(outer));
                shapes.face(colour, 1, a, b, d);
                shapes.face(colour, 1, a, d, c);
                a = c;
                b = d;
            }
            return shapes.mesh();
        }

        /** Distinguish the controlled character from released observations.
         * @return a gold rim at the player's feet
         */
        static Mesh halo() {
            var shapes = new Shapes();
            shapes.foot(.48f, 0xffd883, 40);
            return shapes.mesh();
        }

        /**
         * Make an abstract faceted marker without implying appearance, identity or ownership.
         * @param radius marker radius
         * @param height tip above the ground
         * @param colour identifying colour
         * @return shared token
         */
        static Mesh token(float radius, float height, int colour) {
            var shapes = new Shapes();
            shapes.foot(radius * 1.12f, colour, 12);
            var top = new Vector3f(0, height, 0);
            var bottom = new Vector3f(0, height * .12f, 0);
            for (int i = 0; i < 6; i++) {
                float a = FastMath.TWO_PI * i / 6;
                float b = FastMath.TWO_PI * (i + 1) / 6;
                var left = new Vector3f(radius * FastMath.cos(a), height * .64f, radius * FastMath.sin(a));
                var right = new Vector3f(radius * FastMath.cos(b), height * .64f, radius * FastMath.sin(b));
                float light = .95f - .22f * FastMath.cos(a);
                shapes.face(colour, light, top, left, right);
                shapes.face(colour, light * .62f, bottom, left, right);
            }
            return shapes.mesh();
        }

        /** @return an original five-petal blossom and its stem */
        static Mesh flower() {
            var shapes=new Shapes();
            var top=new Vector3f(0,.27f,0);
            for (int i=0;i<5;i++) {
                float angle=FastMath.TWO_PI*i/5;
                var out=new Vector3f(FastMath.cos(angle),0,FastMath.sin(angle));
                var cross=new Vector3f(-out.z,0,out.x);
                var base=top.add(out.mult(.035f));
                var tip=top.add(out.mult(.18f)).addLocal(0,.04f,0);
                var left=top.add(out.mult(.11f)).addLocal(cross.mult(.055f));
                var right=top.add(out.mult(.11f)).subtractLocal(cross.mult(.055f));
                shapes.face(0xc95ce9,1,base,left,tip);
                shapes.face(0xe292f4,1,base,tip,right);
                shapes.face(0xffcc66,1,top,base,top.add(cross.mult(.035f)));
                shapes.face(0x298954,1,new Vector3f(0,0,0),top,top.add(out.mult(.022f)));
            }
            return shapes.mesh();
        }

        /**
         * Build only disclosed fields. Edge padding and missing definitions have no triangles.
         * @param patch filtered display
         * @param start first patch index in this block
         * @param definitions loaded surface versions
         * @return one mesh or null if the whole block is dark
         */
        static Mesh land(Patch patch, int start, Map<Character, Surface> definitions) {
            var shapes = new Shapes();
            for (int row = 0; row < BLOCK; row++) {
                for (int col = 0; col < BLOCK; col++) {
                    int i = start + row * Patch.SIDE + col;
                    var tile = TerrainTile.read(patch, i, definitions);
                    if (tile != null) shapes.tile(patch.left() + i % Patch.SIDE, -patch.top() - i / Patch.SIDE, tile);
                }
            }
            return shapes.points.isEmpty() ? null : shapes.mesh();
        }

        /**
         * Keep the defined material colour on the south facet and vary natural ground by location.
         * @param x west edge
         * @param z south edge
         * @param tile disclosed fixed information
         */
        private void tile(int x, int z, TerrainTile tile) {
            int rgb = tile.colour();
            char cell = tile.symbol();
            var scenery = Scenery.bySymbol(cell);
            if (scenery != null) {
                if (!tile.memory()) scenery(x + .5f, z - .5f, scenery);
                return;
            }
            var random = new Random(x * 9227689L + z * 37643L);
            float light = Surface.dynamic(cell) ? 1 : .94f + random.nextFloat() * .11f;
            var a = new Vector3f(x, 0, z);
            var b = new Vector3f(x + 1, 0, z);
            var c = new Vector3f(x + 1, 0, z - 1);
            var d = new Vector3f(x, 0, z - 1);
            var centre = new Vector3f(x + .2f + random.nextFloat() * .6f, 0, z - .2f - random.nextFloat() * .6f);
            face(rgb, light, a, b, centre);
            face(rgb, light * .96f, b, c, centre);
            face(rgb, light * 1.06f, c, d, centre);
            face(rgb, light * 1.02f, d, a, centre);
            if (cell == 'f') {
                column(x + .5f, z - .5f, 0, .65f, .11f, .09f, tile.memory() ? rgb : 0x684632);
                column(x + .5f, z - .5f, .42f, 1.48f, .48f, .06f, rgb);
                column(x + .5f, z - .5f, 1, 2, .37f, 0, rgb);
            } else if (cell == '#') {
                column(x + .5f, z - .5f, 0, 1.2f, .5f, .45f, rgb);
                column(x + .5f, z - .5f, 1.2f, 1.32f, .49f, .47f, rgb);
            } else if (Surface.dynamic(cell)) {
                if (tile.height() > 0) {
                    if (tile.walkable()) column(x + .1f, z - .9f, 0, tile.height(), .08f, .06f, rgb);
                    else column(x + .5f, z - .5f, 0, tile.height(), .5f, .44f, rgb);
                }
                if (tile.opaque()) {
                    var east = new Vector3f(x + 1, .02f, z - .12f);
                    var west = new Vector3f(x, .02f, z - .12f);
                    face(rgb, .5f, a, b, east);
                    face(rgb, .5f, a, east, west);
                }
            }
            if (tile.memory()) return;
            if ((cell == 'g' || tile.appearance().equals("land-human-grass")) && random.nextBoolean()) {
                grass(centre, random, light, 0xacca69, 0x49794c);
                if (random.nextInt(4) == 0) {
                    flecks(centre, random, light, 0xffd77b);
                }
            } else if (tile.appearance().equals("land-orc-grass") && random.nextInt(3) == 0) {
                grass(centre, random, light, 0xdcb464, 0x977649);
            } else if (tile.appearance().equals("land-human-paving") || tile.appearance().equals("land-orc-paving")) {
                float seam = .25f + .5f * random.nextFloat();
                var back = new Vector3f(x + seam, .006f, z - .93f);
                var front = new Vector3f(x + seam, .006f, z - .07f);
                int shade = tile.appearance().equals("land-human-paving") ? 0x706150 : 0x926746;
                quad(shade, 1, front, front.add(.024f, 0, 0), back.add(.024f, 0, 0), back);
            } else if (tile.appearance().equals("land-orc-earth") || tile.appearance().equals("land-orc-rock")) {
                if (random.nextBoolean()) flecks(centre, random, light, 0xbb945e);
            } else if (cell == 'w' || cell == 'p') {
                flecks(centre, random, light, 0xb57d55);
            }
        }

        /** @param centre inset position
         * @param random stable cell sequence
         * @param light local brightness
         * @param fresh colour of the upright blade
         * @param shaded colour of the leaning blades */
        private void grass(Vector3f centre, Random random, float light, int fresh, int shaded) {
            for (int i = -1; i <= 1; i++) {
                float tip = .05f + random.nextFloat() * .11f;
                face(i == 0 ? fresh : shaded, light, centre.add(-.04f, .003f, 0),
                        centre.add(i * tip, tip, -.05f), centre.add(.04f, .003f, 0));
            }
        }

        /** Draw one original landscape model at the centre of its authorised marker.
         * @param x east coordinate
         * @param z negative north coordinate
         * @param scenery released shape */
        private void scenery(float x, float z, Scenery scenery) {
            switch (scenery) {
                case HUMAN_WELL -> {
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
                case TIMBER_HOUSE -> {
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
                case ORC_FIRE -> {
                    for (int i = 0; i < 7; i++) {
                        float angle = FastMath.TWO_PI * i / 7;
                        column(x + .41f * FastMath.cos(angle), z + .41f * FastMath.sin(angle),
                                0, .17f, .13f, .085f, 0x726053);
                    }
                    column(x, z, .07f, .72f, .27f, 0, 0xe75723);
                    column(x - .13f, z + .08f, .1f, .41f, .17f, 0, 0xffc15d);
                    column(x + .14f, z - .06f, .08f, .48f, .16f, 0, 0xff993b);
                }
                case ORC_PALISADE -> {
                    for (int log = -1; log <= 1; log++) {
                        float cap = log == 0 ? 1.7f : 1.48f;
                        float centre = x + log * .29f;
                        column(centre, z, 0, cap, .15f, .14f, 0x745039);
                        column(centre, z, cap, cap + .29f, .14f, 0, 0xaf8353);
                    }
                    block(x, z + .13f, .69f, .79f, .43f, .055f, 0x48392b);
                }
                case ORC_HUT -> {
                    column(x, z, 0, .42f, 1.17f, 1.13f, 0x695a4c);
                    column(x, z, .42f, 1.39f, 1.13f, .98f, 0xa57952);
                    column(x, z, 1.37f, 2.16f, 1.28f, .11f, 0x714431);
                    block(x, z + .88f, .15f, 1.2f, .34f, .18f, 0x3c2b21);
                    block(x - .39f, z + .96f, .14f, 1.26f, .065f, .085f, 0x523b2b);
                    block(x + .39f, z + .96f, .14f, 1.26f, .065f, .085f, 0x523b2b);
                }
                case TREE -> {
                    column(x, z, 0, 1.52f, .12f, .075f, 0x674737);
                    column(x, z, 1.19f, 2.1f, .47f, .64f, 0x3d704d);
                    column(x, z, 2.1f, 2.91f, .64f, .07f, 0x5f9050);
                }
                case ROCK -> {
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

        /** @param rgb material colour
         * @param light shade factor
         * @param a first corner
         * @param b second corner
         * @param c third corner
         * @param d fourth corner */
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

        /**
         * Scatter tiny blooms or gravel inside one authorised tile.
         * @param centre inset position
         * @param random stable cell seed
         * @param light local brightness
         * @param colour accent colour
         */
        private void flecks(Vector3f centre, Random random, float light, int colour) {
            for (int i = 0; i < 3; i++) {
                var point = centre.add(random.nextFloat() * .28f - .14f, .006f, random.nextFloat() * .28f - .14f);
                face(colour, light, point.add(-.05f, 0, 0), point.add(.05f, 0, 0), point.add(0, .04f, -.03f));
                face(colour, light * 1.2f, point.add(-.05f, 0, 0), point.add(.05f, 0, 0), point.add(0, 0, .04f));
            }
        }
    }
}
