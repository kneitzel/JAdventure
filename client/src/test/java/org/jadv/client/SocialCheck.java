package org.jadv.client;

import java.nio.file.Files;
import org.jadv.client.combat.TargetMap;
import org.jadv.client.combat.Targets;
import org.jadv.client.session.facade.WorldVisit;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools.Tool;

import static org.jadv.protocol.extension.Wizard.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** JADV-50, 84–86, 88. Two actual account windows and the deliberate missing-peer failure. */
public final class SocialCheck extends AccountWindowCheck {
    /** Prepare a disposable social check.
     * @param args endpoint, shared directory and scenario
     * @throws IllegalArgumentException without an isolated profile or with an invalid scenario
     */
    private SocialCheck(String[] args) { super(args); }

    /** Open the launcher and retain the controlled missing-partner exit.
     * @param args endpoint, shared directory and scenario
     * @throws IllegalArgumentException without an isolated profile or with an invalid scenario
     */
    public static void main(String[] args) {
        new SocialCheck(args).startWindow();
    }

    /** Drive this visitor from entry to the final separation.
     * @throws Exception on a failed check or window error
     */
    @Override
    void scenario() throws Exception {
        enter("mage");
        await("group size", s -> s.world() != null && s.world().frame().actors().stream()
                .anyMatch(a -> a.name().equals(leader ? "Luna" : "Falk") && a.reference() != 0));
        if (alone) throw new AssertionError("Unexpected peer");
        await("live group", s -> s.group() != null);
        overlap();
        party();
        chat();
        separate();
    }

    /** Select the other player in a real shared nameplate. Check the right-click menu separately.
     * @throws Exception on a missing or incorrect selection
     */
    private void overlap() throws Exception {
        event(SDL_EVENT_WINDOW_FOCUS_GAINED, e -> { });
        plate(leader);
        keys(SDLK_DOWN, SDLK_RETURN);
        run(s -> {
            var panel = targets();
            if (panel.target() == null || !panel.target().name().equals(leader ? "Luna" : "Falk")
                    || panel.popup() != leader) throw new AssertionError("overlap");
        });
        if (leader) {
            keys(SDLK_DOWN, SDLK_RETURN);
            if (!rendered(() -> app.getAccount().editing())) throw new AssertionError("invitation preview");
        }
    }

    /** Hit the common personal plate at the initial position.
     * @param secondary whether to open the context menu
     * @throws Exception on a missing plate or a render failure
     */
    private void plate(boolean secondary) throws Exception {
        run(s -> {
            var desk = desk();
            var actors = s.world().frame().actors();
            var targets = new Targets(desk.visit().hero().name());
            targets.update(actors);
            var map = TargetMap.project(actors, targets, desk.camera());
            var plate = map.groups().stream().filter(g -> g.members().size() == 2 && g.members().getFirst().self())
                    .findFirst().orElseThrow().plate();
            if (!targets().click(plate.x() + 8, plate.y() + 8, secondary))
                throw new AssertionError("plate");
            desk.redraw();
        });
    }

    /** End following, issue two clicks within one frame and retire the other player's open choice.
     * @throws Exception on a moved camera, wrong marker, missed endpoint or stale popup
     */
    private void separate() throws Exception {
        if (!leader) {
            run(s -> {
                if (!s.social(data("action", "stop"))) throw new AssertionError("stop");
            });
            await("stopped", s -> s.group() != null && text(s.group(), "following").isEmpty());
            plate(false);
            if (!rendered(() -> targets().popup()))
                throw new AssertionError("open choice");
            Files.createFile(folder.resolve("choice"));
            await("split", s -> !targets().popup());
            Files.createFile(folder.resolve("split"));
        } else {
            await("choice", s -> Files.exists(folder.resolve("choice")));
            run(s -> {
                var desk = desk();
                var camera = desk.camera();
                var origin = camera.centre();
                for (int x : new int[]{19, 20}) {
                    var screen = camera.screen(x, 15, 0);
                    var point = camera.ground(screen.x(), screen.y());
                    desk.visit().move(point, false);
                    var self = WorldVisit.self(desk.visit().hero(), s.world());
                    var ring = desk.visit().actions().destination(s.world(), self, System.nanoTime());
                    if (!origin.equals(camera.centre()) || !point.equals(ring)) throw new AssertionError("ring");
                }
            });
            await("endpoint", s -> s.world() != null && s.world().frame().actors().stream()
                    .anyMatch(a -> a.observation() == 0 && Math.abs(a.x() - 20) < .05
                            && Math.abs(a.y() - 15) < .05 && a.target() == null));
            await("choice retired", s -> Files.exists(folder.resolve("split")));
        }
    }

    /** Check invitation, acceptance, pin, following and status in both directions.
     * @throws Exception on rejected operation, denied observation or timeout
     */
    private void party() throws Exception {
        await("initial list", s -> s.group() != null);
        if (leader) keys(SDLK_RETURN);
        else {
            open(Tool.GROUP);
            await("invitation", s -> s.group() != null && !rows(s.group(), "offers").isEmpty());
            keys(SDLK_TAB, SDLK_TAB, SDLK_TAB, SDLK_TAB, SDLK_RETURN);
        }
        await("members", s -> s.group() != null && rows(s.group(), "members").size() == 2);
        if (leader) {
            event(SDL_EVENT_KEY_DOWN, e -> e.key().key(SDLK_LSHIFT).mod((short) SDL_KMOD_SHIFT));
            event(SDL_EVENT_MOUSE_BUTTON_DOWN, e -> {
                var desk = desk();
                var point = desk.camera().screen(17, 15, 0);
                var settings = app.getContext().getSettings();
                e.button().button((byte) 1).down(true)
                        .x((float) point.x() * settings.getWindowWidth() / desk.width())
                        .y((float) point.y() * settings.getWindowHeight() / (desk.height() + Desk.BAR));
            });
            event(SDL_EVENT_MOUSE_BUTTON_UP, e -> e.button().button((byte) 1));
            event(SDL_EVENT_KEY_UP, e -> e.key().key(SDLK_LSHIFT));
        }
        await("pin", s -> s.group() != null && rows(s.group(), "pins").stream()
                .anyMatch(pin -> "Falk".equals(text(pin, "name")) && "Treffen".equals(text(pin, "label"))));
        if (!leader) {
            open(Tool.GROUP);
            keys(SDLK_TAB);
            type("Falk");
            keys(SDLK_TAB, SDLK_TAB, SDLK_RETURN);
            await("follow", s -> s.group() != null && !text(s.group(), "following").isEmpty());
            Files.createFile(folder.resolve("follow"));
        } else await("other follow", s -> Files.exists(folder.resolve("follow")));
    }

    /** Verify that editing moves the caret only and both live lines arrive.
     * @throws Exception on a lost message, view change or render failure
     */
    private void chat() throws Exception {
        open(Tool.CHAT);
        keys(SDLK_TAB, SDLK_TAB);
        var centre = rendered(() -> desk().camera().centre());
        keys(SDLK_RIGHT);
        if (!rendered(() -> centre.equals(desk().camera().centre()))) throw new AssertionError("camera");
        type(leader ? "Am Brunnen" : "Bin bereit");
        keys(SDLK_RETURN);
        await("chat", s -> s.messages().stream().anyMatch(row -> "GROUP".equals(text(row, "channel"))
                && (leader ? "Luna" : "Falk").equals(text(row, "name"))
                && (leader ? "Bin bereit" : "Am Brunnen").equals(text(row, "body"))));
        Files.createFile(folder.resolve(leader ? "first" : "second"));
        await("peer chat", s -> Files.exists(folder.resolve(leader ? "second" : "first")));
    }
}
