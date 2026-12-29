package org.jadv.client;

import com.jme3.system.lwjgl.LwjglWindow;
import com.jme3.util.BufferUtils;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import javax.imageio.ImageIO;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.render.model.Dragon;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.terrain.Point;
import org.lwjgl.sdl.SDL_Event;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Drive two real game processes only on the disposable local server selected by check-play. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class PlayCheck extends FrameCheck {
    /** Real desktop entry point. */
    private final Launcher app;
    /** Test profile selected in this window. */
    private final String player;
    /** Shared directory containing only this test's signals and evidence. */
    private final Path folder;
    /** Scenario selected by the harness. */
    private final String scenario;
    /** Last release or loading message for diagnostics. */
    private String last = "";

    /** Launch only on an explicit loopback endpoint with isolated settings.
     * @param args address, player, evidence directory and scenario
     * @throws IllegalArgumentException without a disposable profile or loopback endpoint
     */
    public static void main(String[] args) {
        if (!System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))
                || !args[0].matches("ws://127[.]0[.]0[.]1:[0-9]+")) throw new IllegalArgumentException("Testprofil fehlt");
        var options = args[3].startsWith("solo-")
                ? StartMenu.Options.parse("--server=" + args[0], "--player=" + args[1])
                : StartMenu.Options.parse("--server=" + args[0], "--player=" + args[1], "--pair=true");
        var app = new Launcher(options);
        var check = new PlayCheck(app, args[1], Path.of(args[2]), args[3]);
        app.getStateManager().attach(check);
        Thread.ofPlatform().daemon().start(check::exercise);
        app.start();
    }

    /** Wait only for an acknowledged release.
     * @param name test step
     * @param condition required observation
     * @return matching release
     * @throws Exception on timeout or lost session
     */
    private Frame await(String name, Predicate<Frame> condition) throws Exception {
        System.out.println(player + " " + name);
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
        do {
            var frame = rendered(() -> {
                var desk = app.getDesk();
                if (desk == null) return null;
                last = desk.meadow().status();
                var play = desk.meadow().world();
                return play == null ? null : play.frame();
            });
            if (frame != null && condition.test(frame)) return frame;
        } while (System.nanoTime() < end);
        throw new AssertionError(name + " · " + last);
    }

    /** Deliver a hardware-independent key or click through the SDL queue.
     * @param type event kind
     * @param key key code or zero
     * @param x design column
     * @param y design row including the menu
     * @throws IllegalStateException if SDL rejects the event
     */
    private void send(int type, int key, double x, double y) {
        var desktop = (LwjglWindow) app.getContext();
        try (var event = SDL_Event.calloc()) {
            event.type(type).window().windowID(desktop.getWindowId());
            if (type == SDL_EVENT_KEY_DOWN) event.key().key(key).down(true);
            else {
                var desk = app.getDesk();
                var window = desktop.getSettings();
                event.button().button((byte) 1).down(type == SDL_EVENT_MOUSE_BUTTON_DOWN)
                        .x((float) (x * window.getWindowWidth() / desk.width()))
                        .y((float) (y * window.getWindowHeight() / (desk.height() + Desk.BAR)));
            }
            if (!SDL_PushEvent(event)) throw new IllegalStateException("SDL input");
        }
    }

    /** Queue a non-repeating key.
     * @param key key to send
     * @throws Exception on dispatch failure
     */
    private void key(int key) throws Exception {
        rendered(() -> { send(SDL_EVENT_KEY_DOWN, key, 0, 0); return null; });
    }

    /** Queue both halves of a click in one frame.
     * @param x design column
     * @param y design row
     */
    private void click(double x, double y) {
        send(SDL_EVENT_MOUSE_BUTTON_DOWN, 0, x, y);
        send(SDL_EVENT_MOUSE_BUTTON_UP, 0, x, y);
    }

    /** Aim the real camera and click on a projected ground or item.
     * @param point absolute position
     * @throws Exception on projection or dispatch failure
     */
    private void aim(Point point) throws Exception {
        rendered(() -> {
            var rig = app.getDesk().camera();
            rig.pan(point.x() - rig.centre().x(), point.y() - rig.centre().y());
            return null;
        });
        rendered(() -> {
            var rig = app.getDesk().camera();
            var pixel = rig.screen(point.x(), point.y(), 0);
            if (!rig.box().contains((int) pixel.x(), (int) pixel.y())) throw new AssertionError("Off screen");
            click(pixel.x(), pixel.y());
            return null;
        });
    }

    /** Retrieve this local player.
     * @param frame current release
     * @return confirmed actor
     */
    private static Actor self(Frame frame) {
        return frame.actors().stream().filter(a -> a.observation() == 0).findFirst().orElseThrow();
    }

    /** Resolve a loose piece, preferring the western one for identical types.
     * @param frame current release
     * @param type requested definition
     * @return stable instance key
     */
    private static String loose(Frame frame, String type) {
        return frame.ground().keySet().stream().filter(id -> type.equals(frame.types().get(id)))
                .min(java.util.Comparator.comparingDouble(id -> frame.ground().get(id).x())).orElseThrow();
    }

    /** Pick up one specific instance.
     * @param type expected type
     * @return confirmed instance
     * @throws Exception on missing personal update
     */
    private String take(String type) throws Exception {
        Frame before = await("Find " + type, f -> f.ground().keySet().stream().anyMatch(id -> type.equals(f.types().get(id))));
        var id = loose(before, type);
        aim(before.ground().get(id));
        await("Take " + type, f -> f.inventory().contains(id));
        return id;
    }

    /** Click the first visible carried piece.
     * @param id expected instance
     * @throws Exception on inventory disagreement
     */
    private void wear(String id) throws Exception {
        rendered(() -> {
            var box = app.getDesk().group(Tools.Tool.INVENTORY).body();
            click(box.x() + 55, Desk.BAR + box.y() + 42);
            return null;
        });
        await("Wear " + id, f -> self(f).equipped().contains(id) && !f.inventory().contains(id));
    }

    /** Capture the actual framebuffer of the disposable window after scene rendering.
     * @param stage evidence label
     * @throws Exception when image capture fails
     */
    private void capture(String stage) throws Exception {
        var image = rendered(() -> {
            int w = app.getContext().getFramebufferWidth();
            int h = app.getContext().getFramebufferHeight();
            var pixels = BufferUtils.createByteBuffer(w * h * 4);
            app.getRenderer().readFrameBuffer(null, pixels);
            var shot = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int i = 0; i < w * h; i++) {
                int offset = i * 4;
                shot.setRGB(i % w, h - 1 - i / w, (pixels.get(offset) & 255) << 16
                        | (pixels.get(offset + 1) & 255) << 8 | pixels.get(offset + 2) & 255);
            }
            return shot;
        });
        ImageIO.write(image, "png", folder.resolve(player + "-" + stage + ".png").toFile());
    }

    /** Run the selected workflow in one of the two processes. */
    private void exercise() {
        try {
            boolean solo = scenario.startsWith("solo-");
            var initial = await("Join", f -> f.actors().size() == (solo ? 2 : 3));
            capture("start");
            if (solo) {
                key(SDLK_2);
                await("Solo run", f -> f.gait().equals("run") && self(f).action().equals("run"));
                key(SDLK_1);
                await("Solo walk", f -> f.gait().equals("walk") && self(f).action().equals("walk"));
            } else if (scenario.equals("race")) race(initial);
            else if (player.equals("Mira")) observe();
            else {
                switch (scenario) {
                    case "meadow" -> meadow();
                    case "restart" -> {
                        verifyPossessions(await("Restored", f -> self(f).equipped().size() == 2 && f.inventory().size() == 3));
                        cycle();
                    }
                    case "respawn" -> respawn();
                    case "frei", "gesperrt" -> mill();
                    case "hof" -> courtyard();
                    case "verlies" -> dungeon();
                    default -> throw new AssertionError("Unknown scenario");
                }
                capture("done");
                Files.createFile(folder.resolve("done"));
                await("Peer confirmed", f -> Files.exists(folder.resolve("seen")));
            }
            System.out.println("PLAY_OK " + player + " " + scenario);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.err.println("Last status " + last);
            System.exit(1);
        } finally {
            app.stop();
        }
    }

    /** Follow each server phase without predicting landing from a local timer.
     * @throws Exception on absent phases or failed capture
     */
    private void cycle() throws Exception {
        for (String phase : List.of("walk", "run", "fly", "land", "fire")) {
            await(phase, f -> f.actors().stream().anyMatch(a -> Dragon.visible(a) && phase.equals(a.action())));
            rendered(() -> {
                var desk = app.getDesk();
                var dragon = desk.meadow().world().frame().actors().stream().filter(Dragon::visible).findFirst().orElseThrow();
                var rig = desk.camera();
                rig.pan(dragon.x() - rig.centre().x(), dragon.y() - rig.centre().y());
                return null;
            });
            capture(phase);
        }
    }

    /** Check personal privacy and public equipment in the other window.
     * @throws Exception on inconsistent evidence
     */
    private void observe() throws Exception {
        if (scenario.equals("restart")) cycle();
        if (scenario.equals("meadow")) {
            await("Shield and sword", f -> f.actors().stream().anyMatch(a -> a.name().equals("Robin") && a.equipped().size() == 4));
            capture("shield");
            Files.createFile(folder.resolve("shield"));
        }
        await("Finish", f -> Files.exists(folder.resolve("done")) && f.actors().size() == 3
                && f.inventory().isEmpty() && self(f).equipped().isEmpty());
        capture("other");
        Files.createFile(folder.resolve("seen"));
    }

    /** Check movement, replacement of both hands and fresh admission.
     * @throws Exception on a failed interaction
     */
    private void meadow() throws Exception {
        aim(new Point(22.7, 10.3));
        await("Pond", f -> f.notice().contains("nicht erreichbar"));
        aim(new Point(11, 9));
        await("Approach", f -> self(f).target() != null);
        key(SDLK_2);
        await("Run", f -> f.gait().equals("run"));
        aim(new Point(11.2, 12.5));
        await("Redirect", f -> self(f).target() == null && Math.hypot(self(f).x() - 11.2, self(f).y() - 12.5) < .1);
        key(SDLK_HOME);
        for (String type : List.of("chest", "legs", "sword", "shield")) wear(take(type));
        key(SDLK_4);
        await("Block", f -> self(f).action().equals("block"));
        key(SDLK_HOME);
        capture("shield");
        await("Peer observation", f -> Files.exists(folder.resolve("shield")));
        wear(take("greatsword"));
        await("Two hands", f -> self(f).equipped().size() == 3 && f.inventory().size() == 2);
        key(SDLK_HOME);
        key(SDLK_3);
        await("Attack", f -> self(f).action().equals("attack"));
        capture("two-hands");
        rendered(() -> {
            var tab = app.getDesk().getControls().stream().filter(c -> c.action() == Tools.Action.NEXT).findFirst().orElseThrow().box();
            click(tab.x() + 10, tab.y() + Desk.BAR + 10);
            return null;
        });
        rendered(() -> {
            var box = app.getDesk().group(Tools.Tool.EQUIPMENT).body();
            if (box.height() < 248) throw new AssertionError("Equipment view too short");
            click(box.x() + 55, Desk.BAR + box.y() + 42 + 3 * 44);
            return null;
        });
        var saved = await("Free hands", f -> self(f).equipped().size() == 2 && f.inventory().size() == 3);
        Files.writeString(folder.resolveSibling("pieces"), pieces(saved));
        key(SDLK_ESCAPE);
        awaitMenu();
        key(SDLK_RETURN);
        verifyPossessions(await("Rejoin", f -> self(f).equipped().size() == 2 && f.inventory().size() == 3));
    }

    /** Stable test representation of both storage locations.
     * @param frame personal frame
     * @return equipped and carried IDs in deterministic order
     */
    private static String pieces(Frame frame) {
        return self(frame).equipped().stream().sorted().toList() + " / " + frame.inventory().stream().sorted().toList();
    }

    /** Compare permanent identities instead of counts across both kinds of restart.
     * @param frame replacement release
     * @throws java.io.IOException if the original evidence is missing
     */
    private void verifyPossessions(Frame frame) throws java.io.IOException {
        String observed = pieces(frame);
        System.out.println("PIECES " + observed);
        if (!observed.equals(Files.readString(folder.resolveSibling("pieces")))) throw new AssertionError("Replaced IDs");
    }

    /** Wait for the local profile chooser before re-entry.
     * @throws Exception on lost navigation
     */
    private void awaitMenu() throws Exception {
        for (int i = 0; i < 80; i++) if (rendered(() -> app.getDesk() == null)) return;
        throw new AssertionError("Profilwahl");
    }

    /** Request the same ground shield from each window.
     * @param initial shared starting frame
     * @throws Exception on duplicate or missing ownership
     */
    private void race(Frame initial) throws Exception {
        String id = loose(initial, "shield");
        String other = player.equals("Mira") ? "Robin" : "Mira";
        Files.createFile(folder.resolve(player + ".ready"));
        await("Both contenders", f -> Files.exists(folder.resolve(other + ".ready")));
        aim(initial.ground().get(id));
        var after = await("Shield awarded", f -> !f.ground().containsKey(id) && f.ground().size() == 4
                && !f.replyId().isBlank() && f.notice().equals(f.inventory().contains(id)
                ? "Schild aufgenommen" : "Bereits aufgenommen"));
        System.out.println("RACE " + after.replyId() + " " + after.notice());
        Files.writeString(folder.resolve(player), id + " " + after.inventory().contains(id));
        await("Other player", f -> Files.exists(folder.resolve(player.equals("Mira") ? "Robin" : "Mira")));
        capture("race");
    }

    /** Distinguish two shields from one source.
     * @throws Exception on incorrect identity or replacement
     */
    private void respawn() throws Exception {
        String first = take("shield");
        await("Respawn", f -> f.ground().size() == 2);
        String second = take("shield");
        if (first.equals(second)) throw new AssertionError("Stale instance");
        wear(first);
        wear(second);
        await("Swap", f -> f.inventory().contains(first) && self(f).equipped().contains(second));
    }

    /** Compare the same road with the secret barrier active and inactive.
     * @throws Exception on wrong road or missing respawn
     */
    private void mill() throws Exception {
        aim(new Point(12.5, 12.5));
        if (scenario.equals("gesperrt")) await("Barrier", f -> f.notice().contains("nicht erreichbar"));
        else await("Free road", f -> Math.abs(self(f).x() - 12.5) < .1 && self(f).target() == null);
        aim(new Point(15, 12.5));
        await("Bridge", f -> Math.abs(self(f).x() - 15) < .1 && self(f).target() == null);
        take("shield");
        await("New shield", f -> f.ground().size() == 1);
    }

    /**
     * Walk from the garden into the hall using the ordinary desktop input.
     * @throws Exception on wrong fixture, route or evidence
     */
    private void courtyard() throws Exception {
        var entry = new Point(9.5,9.5);
        aim(entry);
        await("Courtyard hall",f -> arrived(f,entry));
        boolean wall = rendered(() -> app.getDesk().meadow().world().patch().edges().stream()
                .anyMatch(edge -> edge.id().equals("halleneingang")));
        if (!wall) throw new AssertionError("Courtyard edge grant missing");
    }

    /**
     * Pick up the original key, click the mounted door, then cross the authorized opening.
     * @throws Exception on an incorrect door state or collection result
     */
    private void dungeon() throws Exception {
        String key = take("ornate-key");
        var approach = new Point(10.44,7.5);
        aim(approach);
        await("Door approach",f -> arrived(f,approach));
        rendered(() -> {
            var rig = app.getDesk().camera();
            var pixel = rig.screen(11,7.5,.64);
            click(pixel.x(),pixel.y());
            return null;
        });
        await("Consumed key", f -> !f.inventory().contains(key));
        boolean opened = rendered(() -> app.getDesk().meadow().world().patch().edges().stream()
                .anyMatch(edge -> edge.id().equals("verliestuer") && !edge.blocksMovement() && !edge.blocksSight()));
        if (!opened) throw new AssertionError("Opened door not reflected in the local frame");
        var beyond = new Point(12.5,7.5);
        aim(beyond);
        await("Door crossing",f -> arrived(f,beyond));
        var flower = new Point(13.5,7.5);
        await("Personal flower", f -> f.ground().entrySet().stream().anyMatch(row -> flower.equals(row.getValue())
                && org.jadv.protocol.model.QuestFlower.TYPE.equals(f.types().get(row.getKey()))));
        aim(flower);
        await("Flower gathered",f -> f.ground().values().stream().noneMatch(flower::equals));
    }

    /**
     * @param frame last accepted visible frame
     * @param point requested ground position
     * @return whether the controlled body reached the goal
     */
    private static boolean arrived(Frame frame,Point point) {
        Actor actor = self(frame);
        return Math.hypot(actor.x()-point.x(),actor.y()-point.y())<.12 && actor.target()==null;
    }

}
