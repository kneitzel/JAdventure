package org.jadv.client;

import com.jme3.system.lwjgl.LwjglWindow;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.render.quality.AdaptiveGraphics;
import org.jadv.client.render.quality.AnimationQuality;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.client.window.GameWindow;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools;
import org.lwjgl.sdl.SDL_Event;

import static org.lwjgl.sdl.SDLEvents.*;

/** Short native check for diagnostic visibility, manual changes and profile restoration. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class GraphicsCheck extends FrameCheck {
    /** Actual single-window launcher. */
    private final Launcher app;
    /** Whether this is the second launch with the same test profile. */
    private final boolean restored;

    /** Launch only on the explicit loopback service and disposable test home.
     * @param args address and expected initial state
     * @throws IllegalArgumentException without the isolated profile
     */
    public static void main(String[] args) {
        if (args.length != 2 || !args[0].matches("ws://127[.]0[.]0[.]1:[0-9]+")
                || !System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))
                || !java.util.Set.of("initial", "restored").contains(args[1]))
            throw new IllegalArgumentException("Nur im isolierten Prüfprofil.");
        var launcher = new Launcher(StartMenu.Options.parse("--server=" + args[0], "--player=Robin"));
        var check = new GraphicsCheck(launcher, args[1].equals("restored"));
        launcher.getStateManager().attach(check);
        Thread.ofPlatform().daemon().start(check::exercise);
        launcher.start();
    }

    /** Exercise only the native UI route and the setting file across startup. */
    private void exercise() {
        int exit = 0;
        try {
            await(desk -> desk.meadow() != null && desk.meadow().world() != null);
            rendered(() -> {
                var desk = app.getDesk();
                desk.getTools().show(Tools.Tool.GRAPHICS);
                desk.releaseChanged();
                return null;
            });
            await(desk -> desk.diagnostics().contains("Bildschirmausgabe ungemessen"));
            await(desk -> desk.diagnostics().contains("Skinning · Hardware")
                    || desk.diagnostics().contains("Skinning · Software aktiv"));
            if (restored) {
                await(desk -> desk.diagnostics().contains("Automatik aus · 60 FPS")
                        && desk.diagnostics().contains("Modelle · Einfach → Einfach")
                        && desk.diagnostics().contains("Animation · Einfach → Einfach"));
                if (new GameWindow(false, 0).scale() != 125) throw new AssertionError("UI profile");
            } else {
                await(desk -> desk.diagnostics().contains("Automatik an · 60 FPS")
                        && desk.diagnostics().contains("Modelle · Ausgewogen → Ausgewogen")
                        && desk.diagnostics().contains("Animation · Ausgewogen → Ausgewogen"));
                change(Tools.Action.MODEL_QUALITY);
                change(Tools.Action.ANIMATION_QUALITY);
                change(Tools.Action.GRAPHICS_AUTO);
                change(Tools.Action.LARGER);
                await(desk -> desk.diagnostics().contains("Automatik aus · 60 FPS")
                        && desk.diagnostics().contains("Modelle · Einfach → Einfach")
                        && desk.diagnostics().contains("Animation · Einfach → Einfach"));
                if (AdaptiveGraphics.read(AdaptiveGraphics.preference())
                        || ModelQuality.read(ModelQuality.preference()) != ModelQuality.SIMPLE
                        || AnimationQuality.read(AnimationQuality.preference()) != AnimationQuality.SIMPLE)
                    throw new AssertionError("manual profile");
            }
        } catch (Exception | AssertionError error) {
            System.err.println("GRAPHICS_FAILURE " + error);
            exit = 1;
        } finally {
            app.stop(true);
        }
        if (exit != 0) System.exit(exit);
        System.out.println(restored ? "GRAPHICS_RESTORED" : "GRAPHICS_DEFAULTS_AND_CONTROLS");
    }

    /** Wait for an observable native control state without recording performance data.
     * @param condition expected property
     * @throws Exception on render failure or an unavailable state
     */
    private void await(Predicate<Desk> condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        do {
            if (rendered(() -> app.getDesk() != null && condition.test(app.getDesk()))) return;
        } while (System.nanoTime() - until < 0);
        throw new AssertionError("diagnostic state");
    }

    /** Open the real options popup, then click a specific SDL control.
     * @param action visible display command
     * @throws Exception on a missing or unresponsive control
     */
    private void change(Tools.Action action) throws Exception {
        rendered(() -> { click(Tools.Action.OPTIONS); return null; });
        await(desk -> desk.popup() == Tools.Action.OPTIONS);
        rendered(() -> { click(action); return null; });
        await(desk -> desk.popup() == null);
    }

    /** Queue both halves of a native click on a painted control.
     * @param action exact chosen control
     */
    private void click(Tools.Action action) {
        var desk = app.getDesk();
        var box = desk.getControls().stream().filter(control -> control.action() == action).findFirst().orElseThrow().box();
        var context = (LwjglWindow) app.getContext();
        var window = context.getSettings();
        float x = (box.x() + box.width() * .5f) * window.getWindowWidth() / desk.width();
        float y = (Desk.BAR + box.y() + box.height() * .5f) * window.getWindowHeight() / (desk.height() + Desk.BAR);
        for (int type : new int[]{SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP}) {
            try (var event = SDL_Event.calloc()) {
                event.type(type).window().windowID(context.getWindowId());
                event.button().button((byte) 1).down(type == SDL_EVENT_MOUSE_BUTTON_DOWN).x(x).y(y);
                if (!SDL_PushEvent(event)) throw new IllegalStateException("SDL input");
            }
        }
    }
}
