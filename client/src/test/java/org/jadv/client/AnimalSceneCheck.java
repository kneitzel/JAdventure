package org.jadv.client;

import com.google.protobuf.Struct;
import com.jme3.anim.SkinningControl;
import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.bounding.BoundingBox;
import com.jme3.font.BitmapFont;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.system.AppSettings;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.model.AnimalRig;
import org.jadv.client.render.model.Artwork;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.session.facade.WorldVisit;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Surface;

/** Native SDL framebuffer witness for ordinary observations and controlled model phases. */
public final class AnimalSceneCheck extends SimpleApplication {
    private static final int WIDTH = 960;
    private static final int HEIGHT = 600;
    private static final int SETTLE_FRAMES = 4;
    private static final List<String> STATES = List.of("idle", "walk", "run", "attack", "hit", "death", "dead");
    private static final double[] TIMES = {.4, .31, .19, AnimalAppearance.CONTACT_SECONDS, .16, .51, .25};
    private static final Map<AnimalAppearance, Double> HEIGHTS = Map.of(
            AnimalAppearance.HARE, .784, AnimalAppearance.RAT, .343, AnimalAppearance.WOLF, .903, AnimalAppearance.ALPHA, 1.151);

    private final Path output;
    private final String mode;
    private final List<Take> takes = new ArrayList<>();
    private final CameraRig camera = new CameraRig();
    private final Map<AnimalAppearance, Difference> idle = new EnumMap<>(AnimalAppearance.class);
    private PersonalScene scene;
    private int frame;
    private int take;
    private long clock;
    private int[] floor;
    private int width;
    private int height;
    private int[] beforeContact;
    private Node beforeInterrupt;

    private AnimalSceneCheck(Path input, Path output, String mode) throws IOException {
        super(new AppState[0]);
        this.output = Files.createDirectories(output);
        this.mode = mode;
        prepare(input);
        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · Tiermodelle");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(WIDTH, HEIGHT);
        config.setGammaCorrection(false);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        setSettings(config);
    }

    /** @param args ordinary frame directory, native evidence directory and standard, corrupt, or missing mode */
    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !Set.of("standard", "corrupt", "missing").contains(args[2])
                || !System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalArgumentException("Expected isolated native proof profile and mode");
        }
        new AnimalSceneCheck(Path.of(args[0]), Path.of(args[1]), args[2]).start();
    }

    /** Read actual account responses and derive synthetic phase probes using the released family and identity. */
    private void prepare(Path input) throws IOException {
        var live = new EnumMap<AnimalAppearance, View>(AnimalAppearance.class);
        for (var appearance : AnimalAppearance.values()) {
            String key = lower(appearance);
            var packet = AccountPacket.decode(Files.readAllBytes(input.resolve(key + ".packet")), true);
            var hero = packet.roster().heroes().stream().filter(row -> row.id().equals(packet.roster().selected()))
                    .findFirst().orElseThrow();
            var wirePlay = packet.play();
            var receiver = new Updates();
            var frame = receiver.apply(wirePlay);
            require(frame != null && receiver.terrain() != null, "Unreadable ordinary view for " + key);
            var play = new Play(null, frame, wirePlay.sequence(), 0, List.of(), true, true, wirePlay.tick(),
                    null, receiver.terrain(), wirePlay.inventoryRevision(), null, null, null, null, List.of());
            String target = Files.readString(input.resolve(key + ".selection"));
            var animal = play.frame().actors().stream().filter(row -> row.key().equals(target)).findFirst().orElseThrow();
            require(animal.animal() == appearance && animal.reference() > 0, "Authorised " + key + " target required");
            var surfaces = new HashMap<Character, Surface>();
            var wire = Struct.parseFrom(Files.readAllBytes(input.resolve(key + ".terrain")));
            for (var row : Wizard.rows(wire, "definitions")) {
                int code = Wizard.index(row, "symbol");
                surfaces.put((char) code, Surface.read(row, code, Wizard.index(row, "version")));
            }
            var view = new View(hero, play, Map.copyOf(surfaces), animal);
            live.put(appearance, view);
            if (mode.equals("standard") || appearance == AnimalAppearance.HARE || appearance == AnimalAppearance.WOLF) {
                takes.add(new Take(key + "-ordinary", view, Role.LIVE));
            }
        }
        if (!mode.equals("standard")) return;
        var first = live.get(AnimalAppearance.HARE);
        takes.add(new Take("flat-baseline", calibrated(first, null, takes.size() + 1), Role.BASE));
        for (var appearance : AnimalAppearance.values()) {
            var original = live.get(appearance);
            String key = lower(appearance);
            for (int index = 0; index < STATES.size(); index++) {
                String phase = STATES.get(index);
                if (phase.equals("attack")) add(key + "-before-contact", original, "attack", .16, 90, Role.PRE_CONTACT);
                add(key + "-" + phase, original, phase, TIMES[index], 90, index == 0 ? Role.IDLE : Role.PHASE);
                if (phase.equals("attack")) add(key + "-interrupt", original, "idle", .2, 90, Role.INTERRUPT);
            }
            add(key + "-reverse", original, "idle", .4, 270, Role.PHASE);
        }
    }

    private void add(String file, View source, String action, double elapsed, double heading, Role role) {
        var animal = source.animal;
        long reference = action.equals("death") || action.equals("dead") ? 0 : animal.reference();
        // Keep the calibrated silhouette independent of the live observation's danger ring.
        var body = new Actor(animal.name(), 16, 16, heading, action, elapsed, Set.of(), null,
                reference, 0, animal.observation(), null, "", Map.of(), Map.of(), animal.animal());
        takes.add(new Take(file, calibrated(source, body, takes.size() + 1), role));
    }

    /** Fixed terrain, light, camera scale and player allow poses and proportions to be compared. */
    private static View calibrated(View source, Actor animal, int sequence) {
        var hero = source.hero;
        var person = new Actor(hero.name(), 16, 20, 0, "idle", .2, Set.of(), null);
        var rows = animal == null ? List.of(person) : List.of(person, animal);
        var frame = new Frame(sequence, rows, Map.of(), Map.of(), Set.of(), "walk", "", "");
        var patch = new Patch(0, 0, "g".repeat(Patch.SIDE * Patch.SIDE));
        var play = new Play(null, frame, sequence, 0, List.of(), true, true, sequence, null, patch,
                null, null, null, null, null, List.of());
        return new View(hero, play, Map.of(), animal);
    }

    @Override protected BitmapFont loadGuiFont() { return null; }

    @Override public void simpleInitApp() {
        Models models;
        if (mode.equals("corrupt")) {
            try {
                var local = Files.createDirectories(output.resolve("local"));
                Files.writeString(local.resolve("hare.glb"), "purposefully invalid local fixture");
                models = Models.open(assetManager, local);
                require(!models.local(Artwork.animal(AnimalAppearance.HARE)), "Corrupt local hare accepted");
                require(models.notices().stream().anyMatch(line -> line.contains("hare") && line.contains("Paket")),
                        "No scope-specific packaged fallback notice: " + models.notices());
            } catch (IOException failure) {
                throw new IllegalStateException("Local fallback setup", failure);
            }
        } else models = new Models(assetManager);
        scene = new PersonalScene(models, renderManager, () -> clock);
        camera.layout(WIDTH, HEIGHT, new Tools.Box(0, 0, WIDTH, HEIGHT));
    }

    @Override public void simpleUpdate(float tpf) {
        var step = takes.get(take);
        if (frame % SETTLE_FRAMES == 0 && step.role == Role.LIVE) scene.hide();
        var view = step.view;
        var self = WorldVisit.self(view.hero, view.play);
        camera.accept(self, view.play.patch());
        camera.centrePlayer();
        int magnification = step.role == Role.LIVE ? 120 : 150;
        camera.zoom((magnification - camera.percent()) / 10., WIDTH / 2., HEIGHT / 2.);
        String selected = step.role == Role.LIVE ? view.animal.key() : "";
        clock += 50_000_000L;
        scene.show(cam.getWidth(), cam.getHeight(), view.hero, view.play, camera, view.play.patch(), view.surfaces,
                view.play.frame().actors(), null, selected);
        scene.update();
    }

    @Override public void simpleRender(RenderManager manager) {
        if (++frame % SETTLE_FRAMES != 0) return;
        try {
            var step = takes.get(take);
            var pixels = capture(output.resolve(step.label + ".png"));
            verify(manager, step, pixels);
            if (++take == takes.size()) {
                if (mode.equals("standard")) {
                    require(idle.get(AnimalAppearance.ALPHA).height > idle.get(AnimalAppearance.WOLF).height,
                            "Alpha silhouette height must exceed wolf at the same camera scale: " + idle);
                    require(idle.get(AnimalAppearance.HARE).height > idle.get(AnimalAppearance.RAT).height,
                            "Hare stature must exceed rat at the same camera scale: " + idle);
                }
                System.out.printf("ANIMAL_SCENE_OK %s scenes=%d framebuffer=%dx%d%n", mode, take, width, height);
                scene.close();
                stop();
            }
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot verify native capture", failure);
        }
    }

    private void verify(RenderManager manager, Take step, int[] pixels) throws ReflectiveOperationException {
        if (step.role == Role.BASE) {
            floor = pixels;
            return;
        }
        var actor = step.view.animal;
        var view = manager.getMainView("Aufenthalt");
        var stage = (Node) view.getScenes().getFirst();
        var node = stage.getChild(actor.key());
        require(node != null, "Observation key missing: " + step.label);
        var screen = view.getCamera().getScreenCoordinates(node.getWorldTranslation());
        require(screen.x > 0 && screen.x < width && screen.y > 0 && screen.y < height && screen.z > 0 && screen.z < 1,
                "Actor outside native view: " + step.label);
        if (mode.equals("missing") && actor.animal() == AnimalAppearance.HARE) {
            require(node instanceof Geometry && node.getControl(SkinningControl.class) == null,
                    "Missing hare must reduce to one neutral glyph: " + step.label);
            System.out.printf("ANIMAL_GLYPH %s%n", step.label);
            return;
        }
        var field = PersonalScene.class.getDeclaredField("animals");
        field.setAccessible(true);
        var rig = (AnimalRig) ((Map<?, ?>) field.get(scene)).get(actor.key());
        require(rig != null && rig.model() == node, "Packaged rig was not attached: " + step.label);
        require(Math.abs(node.getWorldTranslation().y) < .001, "Ground anchor misplaced: " + step.label);
        if (step.role == Role.LIVE) {
            System.out.printf("ANIMAL_ORDINARY %s reference=%d%n", step.label, actor.reference());
            return;
        }
        var difference = difference(floor, pixels, width, height);
        require(difference.pixels >= 20, "No rendered animal pixels: " + step.label + " " + difference);
        String action = actor.action();
        require(rig.clock().getCurrentAction() == rig.clock().action(rig.actions().get(action)),
                "Wrong confirmed action " + step.label);
        double length = rig.clock().getCurrentAction().getLength();
        if (step.role == Role.IDLE) {
            idle.put(actor.animal(), difference);
            require(node.getWorldBound() instanceof BoundingBox, "Missing native animal bounds");
            var box = (BoundingBox) node.getWorldBound();
            require(Math.abs(2 * box.getYExtent() - HEIGHTS.get(actor.animal())) < .22,
                    "Unexpected size of " + step.label + ": " + (2 * box.getYExtent()));
            require(box.getCenter().y - box.getYExtent() > -.06,
                    "Idle model extends below game ground: " + step.label);
        }
        if (step.role == Role.PRE_CONTACT) {
            beforeContact = pixels;
            beforeInterrupt = rig.model();
            require(rig.clock().getTime() < length * AnimalRig.CONTACT, "Early contact " + step.label);
        } else if (action.equals("attack")) {
            require(Math.abs(rig.clock().getTime() - length * AnimalRig.CONTACT) < .002,
                    "Incorrect confirmed contact " + step.label + " at " + rig.clock().getTime());
            require(difference(beforeContact, pixels, width, height).pixels > 8, "Attack pose was visually static");
        } else if (step.role == Role.INTERRUPT) {
            require(beforeInterrupt == rig.model(), "Attack interruption changed observation identity");
            require(Math.abs(rig.clock().getTime() - .2) < .002, "Interrupted attack retained obsolete phase");
        } else if (action.equals("dead")) {
            require(Math.abs(rig.clock().getTime() - length) < .002, "Dead pose was restarted as a loop");
            require(difference.height < idle.get(actor.animal()).height, "Defeated silhouette did not settle: " + step.label);
        }
        if (step.role == Role.IDLE || step.label.endsWith("-reverse")) verifyHeading(rig, actor, step.label);
        System.out.printf("ANIMAL_PHASE %s pixels=%d extent=%dx%d phase=%.4f%n",
                step.label, difference.pixels, difference.width, difference.height, rig.clock().getTime());
    }

    /** Verify the actual model's longitudinal axis in game coordinates using its two joints. */
    private static void verifyHeading(AnimalRig rig, Actor actor, String label) {
        var armature = rig.skin().getArmature();
        var spine = armature.getJoint("root").getModelTransform().getTranslation();
        var head = armature.getJoint("head").getModelTransform().getTranslation();
        var spatial = rig.skin().getSpatial();
        var ground = spatial.localToWorld(head, new Vector3f()).subtractLocal(spatial.localToWorld(spine, new Vector3f()));
        ground.y = 0;
        ground.normalizeLocal();
        double heading = Math.toRadians(actor.heading());
        double dot = ground.x * Math.sin(heading) + ground.z * Math.cos(heading);
        require(dot > .95, "Native body faces the wrong way in " + label + " dot=" + dot);
    }

    private int[] capture(Path image) throws IOException {
        width = context.getFramebufferWidth();
        height = context.getFramebufferHeight();
        var bytes = ByteBuffer.allocateDirect(width * height * 4);
        renderer.readFrameBuffer(null, bytes);
        var pixels = new int[width * height];
        for (int y = height - 1; y >= 0; y--) {
            for (int x = 0; x < width; x++) pixels[y * width + x] = bytes.getInt() >>> 8;
        }
        var result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        result.setRGB(0, 0, width, height, pixels, 0, width);
        ImageIO.write(result, "png", image.toFile());
        return pixels;
    }

    private static Difference difference(int[] before, int[] after, int width, int height) {
        require(before.length == after.length, "Framebuffer resized during proof");
        int left = width, right = -1, top = height, bottom = -1, changes = 0;
        for (int index = 0; index < before.length; index++) {
            if (before[index] == after[index]) continue;
            changes++;
            int x = index % width, y = index / width;
            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
        }
        return new Difference(changes, Math.max(0, right - left + 1), Math.max(0, bottom - top + 1));
    }

    private static String lower(AnimalAppearance appearance) { return appearance.name().toLowerCase(Locale.ROOT); }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    @Override public void handleError(String message, Throwable cause) {
        System.err.println(message);
        if (cause != null) cause.printStackTrace();
        System.exit(4);
    }

    private enum Role { LIVE, BASE, IDLE, PHASE, PRE_CONTACT, INTERRUPT }
    private record View(Hero hero, Play play, Map<Character, Surface> surfaces, Actor animal) {}
    private record Take(String label, View view, Role role) {}
    private record Difference(int pixels, int width, int height) {}
}
