package org.jadv.client;

import com.jme3.app.SimpleApplication;
import com.jme3.app.state.AppState;
import com.jme3.font.BitmapFont;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.system.AppSettings;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import org.jadv.client.combat.TargetMap;
import org.jadv.client.combat.Targets;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.exploration.ExploreMap;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.QuestGuide;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;

/** Native ground ring witness using two ordinary hares and their ordinary human namesake. JADV-205 covers the simultaneous quest ring and map guide. */
public final class AnimalSelectionCheck extends SimpleApplication {
    /** Native window width in design units. */
    private static final int WIDTH = 960;
    /** Native window height in design units. */
    private static final int HEIGHT = 600;
    /** Consecutive native frames for each inspected release. */
    private static final int SETTLE_FRAMES = 4;
    private static final Point EXPLORED_QUEST_CELL=new Point(23.5,23.5);
    /** Destination for the two native screenshots. */
    private final Path output;
    /** Local ordinary player from the binary server response. */
    private final Hero hero;
    /** First observed hare, settled at its calibrated measurement position. */
    private final Actor first;
    /** Second observed hare with its independent personal reference. */
    private final Actor second;
    /** Ordinary player named Hase admitted to the same bundled visit. */
    private final Actor human;
    /** Controlled hostile animal used to verify an independent red marker. */
    private final Actor wolf;
    /** Admitted character visible in its own world view. */
    private final Actor self;
    /** Normal game projection at a controlled zoom. */
    private final CameraRig camera = new CameraRig();
    /** Uniform approved terrain for repeatable marker contrast. */
    private final Patch flat = new Patch(0, 0, "g".repeat(Patch.SIDE * Patch.SIDE));
    /** Native personal scene driven by each controlled release. */
    private PersonalScene scene;
    /** First observed hostile marker, retained through the selection switch. */
    private Spatial enemyRing;
    /** Local native scene time in nanoseconds. */
    private long clock;
    /** Count of native frames rendered so far. */
    private int frame;
    /** Current stage among the two selections, defeat and withdrawal. */
    private int take;

    /** Load real authorised identities and arrange constant geometry for the marker check.
     * @param input ordinary proof response and personal observation keys
     * @param output native screenshot destination
     * @throws IOException if the input cannot be decoded or the destination created */
    private AnimalSelectionCheck(Path input, Path output) throws IOException {
        super(new AppState[0]);
        this.output = Files.createDirectories(output);
        var packet = AccountPacket.decode(Files.readAllBytes(input.resolve("namesakes.packet")), true);
        hero = packet.roster().heroes().stream().filter(row -> row.id().equals(packet.roster().selected()))
                .findFirst().orElseThrow();
        var rows = new Updates().apply(packet.play()).actors();
        var keys = Files.readAllLines(input.resolve("namesakes.selection"));
        self = pose(rows.stream().filter(row -> row.observation() == 0).findFirst().orElseThrow(), 18, 19.5);
        first = pose(row(rows, keys.get(0)), 15.4, 15.5);
        second = pose(row(rows, keys.get(1)), 18.1, 15.5);
        human = pose(row(rows, keys.get(2)), 15, 18.5);
        require(first.animal() == AnimalAppearance.HARE && second.animal() == AnimalAppearance.HARE && human.form() != null,
                "Distinct ordinary appearances required");
        wolf = new Actor("Wolf", 21, 16, 280, "idle", 0, Set.of(), null, 922, -1, 922, null, "",
                Map.of(), Map.of(), AnimalAppearance.WOLF, new Actor.Inspection(4, 100, true));

        setShowSettings(false);
        setPauseOnLostFocus(false);
        var config = new AppSettings(true);
        config.setTitle("JAdventure · Exemplarwahl");
        config.setRenderer(AppSettings.LWJGL_OPENGL32);
        config.setX11PlatformPreferred(true);
        config.setWindowSize(WIDTH, HEIGHT);
        config.setGammaCorrection(false);
        config.setUseInput(false);
        config.setAudioRenderer(null);
        setSettings(config);
    }

    /** @param args ordinary H2 proof inputs and output directory
     * @throws Exception if the runtime check cannot start */
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))) {
            throw new IllegalArgumentException("Expected proof input, output and isolated profile");
        }
        new AnimalSelectionCheck(Path.of(args[0]), Path.of(args[1])).start();
    }

    @Override protected BitmapFont loadGuiFont() { return null; }

    @Override public void simpleInitApp() {
        scene = new PersonalScene(new Models(assetManager), renderManager, () -> clock);
        camera.layout(WIDTH, HEIGHT, new Tools.Box(0, 0, WIDTH, HEIGHT));
        camera.accept(self, flat);
        camera.centrePlayer();
        camera.zoom(5, WIDTH / 2., HEIGHT / 2.);
    }

    @Override public void simpleUpdate(float tpf) {
        long sequence = take + 1;
        var rows = new ArrayList<>(List.of(self, first, human));
        if (take < 2) rows.addAll(List.of(second, wolf));
        if (take == 2) rows.addAll(List.of(dead(second), dead(wolf)));
        if (take == 3) rows.add(new Actor(second.name(), second.x(), second.y(), second.heading(), "idle", .1,
                Set.of(), null, 923, 0, 923, null, "", Map.of(), Map.of(), second.animal(), second.inspection()));
        if (take>=4) rows.add(wolf.withQuestSupplier(take==4));
        var release = new Frame(sequence, rows, Map.of(), Map.of(), Set.of(), "walk", "", "");
        var play = new Play(null, release, sequence, 0, List.of(), true, true, sequence, null, flat,
                null, null, null, null, null, List.of());
        clock += 50_000_000L;
        scene.show(cam.getWidth(), cam.getHeight(), hero, play, camera, flat, Map.of(), rows, null,
                take>=4?wolf.key():take==0?first.key():second.key());
        scene.update();
    }

    @Override public void simpleRender(RenderManager manager) {
        if (++frame % SETTLE_FRAMES != 0) return;
        try {
            var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
            String hostile = "Feindring " + wolf.key();
            require(stage.getChild(first.key()) != null && stage.getChild(human.key()) != null, "Missing visible namesakes");
            long hostileCount = stage.getChildren().stream().filter(child -> child.getName() != null && child.getName().startsWith("Feindring ")).count();
            if (take < 2) {
                at(stage.getChild("Auswahl"), take == 0 ? first : second);
                at(stage.getChild(hostile), wolf);
                require(hostileCount == 1, "Exactly one hostile ground ring expected");
                require(stage.getChildren().stream().filter(child -> "Auswahl".equals(child.getName())).count() == 1,
                        "Exactly one personal ground ring expected");
                if (take == 0) enemyRing = stage.getChild(hostile);
                require(enemyRing == stage.getChild(hostile), "Hostile ring was changed by personal selection");
                capture(output.resolve(take == 0 ? "erster-hase.png" : "zweiter-hase.png"),
                        List.of(self, first, second, human, wolf), take == 0 ? first : second);
            } else if (take<4) {
                require(hostileCount == 0 && stage.getChild("Auswahl") == null, "Expired ring persisted");
                require((stage.getChild(second.key()) != null) == (take == 2), "Old body not withdrawn on time");
            } else {
                at(stage.getChild("Auswahl"),wolf);
                at(stage.getChild(hostile),wolf);
                var needed=stage.getChild("Questring "+wolf.key());
                if (take==4) at(needed,wolf);
                else require(needed==null,"Fulfilled need should clear only the yellow ring");
                var rows=List.of(self,first,human,wolf.withQuestSupplier(take==4));
                capture(output.resolve(take==4?"quest-drei-ringe.png":"quest-ringe-nach-erfuellung.png"),rows,wolf);
                inspectMapGuides();
            }
            if (++take==4) System.out.printf("ANIMAL_SELECTION_NATIVE_OK selected=%s,%s hostile=%s screenshots=2%n",
                    first.key(), second.key(), wolf.key());
            if (take==6) {
                System.out.println("QUEST_GUIDANCE_NATIVE_OK independent-rings=3 withdrawal=yellow-only map=direction-then-explored");
                scene.close();
                stop();
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot save native ring capture", failure);
        }
    }

    /** Check actual native ring colors and render the ordinary nameplate layer into the screenshot.
     * @param file screenshot output
     * @param rows current personally released namesakes and hostile fixture
     * @param selected actor owning the current personal marker
     * @throws IOException if the capture cannot be written */
    private void capture(Path file, List<Actor> rows, Actor selected) throws IOException {
        int width = context.getFramebufferWidth(), height = context.getFramebufferHeight();
        var bytes = ByteBuffer.allocateDirect(width * height * 4);
        renderer.readFrameBuffer(null, bytes);
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var pixels = new int[width * height];
        int cyan = 0, red = 0, yellow=0;
        for (int line = height - 1; line >= 0; line--) {
            for (int x = 0; x < width; x++) {
                int rgb = bytes.getInt() >>> 8;
                if (rgb == 0x8cffff) cyan++;
                if (rgb == 0xf65b5b) red++;
                if (rgb == 0xffd12e) yellow++;
                pixels[line * width + x] = rgb;
            }
        }
        require(cyan >= 5 && red >= 5, "Ground rings missing from native pixels " + cyan + "/" + red);
        require(take==4?yellow>=5:yellow==0,"Quest ring did not match the release in native pixels "+yellow);
        image.setRGB(0, 0, width, height, pixels, 0, width);
        var targets = new Targets(self.name());
        targets.update(rows);
        var canvas = image.createGraphics();
        try {
            canvas.scale((double) width / WIDTH, (double) height / HEIGHT);
            TargetMap.project(rows, targets, camera).draw(canvas, selected.key());
        } finally {
            canvas.dispose();
        }
        ImageIO.write(image, "png", file.toFile());
    }

    /** Check the real map pane with an unexplored direction and then a personally known fixed square. */
    private void inspectMapGuides() throws IOException {
        var image=new BufferedImage(256,210,BufferedImage.TYPE_INT_RGB);
        var draw=image.createGraphics();
        boolean explored=take==5;
        var guide=explored?new QuestGuide(null,EXPLORED_QUEST_CELL):new QuestGuide(QuestGuide.Direction.EAST,null);
        var centre=new Point(20,20);
        try {
            ExploreMap.draw(draw,new Tools.Box(0,0,256,210),flat,new Point(self.x(),self.y()),centre,Map.of(),null,List.of(guide));
        } finally {
            draw.dispose();
        }
        int mark=image.getRGB(139,95)&0xffffff;
        require((mark==0xffd12e)==explored,"Only explored guide may place a map mark");
        boolean margin=false;
        for (int y=175;y<210;y++) for (int x=0;x<180;x++) if ((image.getRGB(x,y)&0xffffff)==0xffd12e) margin=true;
        require(margin!=explored,"Unexplored map needs direction text without a map mark");
        ImageIO.write(image,"png",output.resolve(explored?"quest-karte-bekannt.png":"quest-karte-richtung.png").toFile());
    }

    /** @param rows ordinary account projection
     * @param key authorised observation identity
     * @return the corresponding personally released actor */
    private static Actor row(List<Actor> rows, String key) {
        return rows.stream().filter(row -> row.key().equals(key)).findFirst().orElseThrow();
    }

    /** @param actor ordinary released appearance and permission
     * @param x calibrated world X
     * @param y calibrated world depth
     * @return the same released appearance in the fixed comparison layout */
    private static Actor pose(Actor actor, double x, double y) {
        return new Actor(actor.name(), x, y, actor.heading(), "idle", .4, Set.of(), null, actor.reference(),
                actor.attitude(), actor.observation(), actor.form(), actor.vocation(), Map.of(), Map.of(), actor.animal(),
                actor.inspection());
    }

    /** @param actor previously acknowledged observation
     * @return continuation of that observation in the defeated pose with no actionable reference */
    private static Actor dead(Actor actor) {
        return new Actor(actor.name(), actor.x(), actor.y(), actor.heading(), "dead", .2, Set.of(), null,
                0, actor.attitude(), actor.observation(), null, "", Map.of(), Map.of(), actor.animal(),
                new Actor.Inspection(actor.inspection().level(), 0, false));
    }

    /** Confirm exact placement over the referenced body.
     * @param spatial expected native ground marker
     * @param actor actor owning this marker */
    private static void at(Spatial spatial, Actor actor) {
        require(spatial != null, "Missing ring for " + actor.key());
        var point = spatial.getLocalTranslation();
        require(Math.abs(point.x - actor.x()) < .02 && Math.abs(point.z + actor.y()) < .02,
                "Ring positioned on wrong body " + actor.key() + " at " + point);
    }

    /** @param valid native proof condition
     * @param message failure detail */
    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    @Override public void handleError(String message, Throwable cause) {
        System.err.println(message);
        if (cause != null) cause.printStackTrace();
        System.exit(4);
    }
}
