package org.jadv.client;

import com.jme3.system.lwjgl.LwjglWindow;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jadv.client.combat.TargetPanel;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Game;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Test-only launch, disposable accounts and frame-synchronised input for real game windows. */
abstract class AccountWindowCheck extends FrameCheck {
    /** Actual game application. */
    final Launcher app;
    /** Test-only loopback endpoint. */
    final String url;
    /** One of two disposable characters. */
    final boolean leader;
    /** Fail the size check if a second visitor never appears. */
    final boolean alone;
    /** Directory shared only between these two processes. */
    final Path folder;

    /** Read this window's workspace on the render thread.
     * @return active desk
     */
    final Desk desk() { return app.getAccount().getDesk(); }

    /** Look up the current target controller after admission.
     * @return target panel for this visit
     */
    final TargetPanel targets() { return desk().visit().actions().targets(); }

    /** Launch with the normal menu. Do not use any existing account or profile.
     * @param args loopback endpoint, temporary folder and scenario
     * @throws IllegalArgumentException without an isolated profile or with an unexpected role
     */
    AccountWindowCheck(String[] args) {
        if (args.length != 3 || !System.getProperty("user.home").equals(System.getProperty("jadventure.check.home"))
                || !args[0].matches("wss?://127[.]0[.]0[.]1:[0-9]+")
                || !java.util.Set.of("first", "second", "alone").contains(args[2])) {
            throw new IllegalArgumentException("Isolated profile required");
        }
        url = args[0];
        leader = !"second".equals(args[2]);
        alone = "alone".equals(args[2]);
        folder = Path.of(args[1]);
        String certificate = System.getenv("JADV_TEST_M2_CERTIFICATE");
        var options = certificate == null ? StartMenu.Options.parse("--server=" + url)
                : StartMenu.Options.parse("--server=" + url, "--server-certificate=" + certificate);
        app = new Launcher(options);
    }

    /** Start jME with its event loop on the first thread. */
    final void startWindow() {
        app.getStateManager().attach(this);
        Thread.ofPlatform().start(this::exercise);
        app.start();
    }

    /** Exercise one complete window with an isolated account.
     * @throws Exception on a failed assertion or native failure
     */
    abstract void scenario() throws Exception;

    /** Observe the error status only after jME has finished releasing native resources. */
    private void exercise() {
        int result = 0;
        try {
            scenario();
            System.out.println("WINDOW_OK");
        } catch (Throwable failure) {
            if (failure instanceof java.util.concurrent.ExecutionException && failure.getCause() != null)
                failure = failure.getCause();
            System.err.println("WINDOW_FAILURE " + (failure instanceof AssertionError ? failure.getMessage()
                    : failure.getClass().getSimpleName()));
            result = 1;
        } finally {
            app.stop(true);
        }
        System.out.println("WINDOW_CLOSED");
        if (result != 0) System.exit(result);
    }

    /** Wait for a released state, without printing private values.
     * @param step controlled diagnostic
     * @param test condition on the render thread
     * @throws Exception on timeout or render failure
     */
    final void await(String step, Predicate<AccountSession> test) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(alone && step.equals("group size") ? 2 : 25);
        do {
            if (rendered(() -> app.getAccount() != null && test.test(app.getAccount().getSession()))) return;
        } while (System.nanoTime() < end);
        throw new AssertionError(step);
    }

    /** Execute one controller change after drawing.
     * @param action test input
     * @throws Exception on application failure
     */
    final void run(Consumer<AccountSession> action) throws Exception {
        rendered(() -> {
            action.accept(app.getAccount().getSession());
            return null;
        });
    }

    /** Select account access through the real startup menu.
     * @throws Exception on native input or missing form
     */
    final void enter(String vocation) throws Exception {
        openEntry();
        String login = leader ? "Robin" : "Mira";
        String secret = System.getenv("JADV_TEST_SECRET");
        run(s -> s.enter(url, login, secret, true));
        await("register", s -> s.page() == Page.ENTRY && s.status().contains("Konto erstellt"));
        run(s -> s.enter(url, login, secret, false));
        await("login", s -> s.page() == Page.ACCOUNT);
        run(AccountSession::list);
        await("roster", s -> s.page() == Page.ROSTER);
        run(s -> s.create(leader ? "Falk" : "Luna", "human", vocation));
        await("create", s -> s.page() == Page.ROSTER && !s.roster().heroes().isEmpty());
        run(s -> s.select(s.roster().heroes().getFirst().id()));
        await("select", s -> s.page() == Page.ROSTER && s.roster().selected() != null);
        run(s -> s.join(""));
        await("world", s -> s.world() != null && desk().camera() != null);
    }

    /** Open the ordinary account entry via the running launcher's native key queue.
     * @throws Exception on focus loss or a missing entry form
     */
    final void openEntry() throws Exception {
        rendered(() -> null);
        rendered(() -> {
            try (var event = SDL_Event.calloc()) {
                event.type(SDL_EVENT_KEY_DOWN).window().windowID(((LwjglWindow) app.getContext()).getWindowId());
                event.key().key(SDLK_RETURN).down(true);
                if (!SDL_PushEvent(event)) throw new IllegalStateException("SDL input");
            }
            return null;
        });
        await("entry", s -> s.page() == Page.ENTRY);
    }

    /** Use one complete native event on the rendered window.
     * @param type event type
     * @param fill event payload
     * @throws Exception on render failure
     */
    final void event(int type, Consumer<SDL_Event> fill) throws Exception {
        run(s -> {
            try (var event = SDL_Event.calloc()) {
                event.type(type);
                fill.accept(event);
                app.getAccount().workspace(event);
            }
        });
    }

    /** Operate controls using nonrepeating keys.
     * @param keys sequence of SDL codes
     * @throws Exception on render failure
     */
    final void keys(int... keys) throws Exception {
        for (int code : keys) event(SDL_EVENT_KEY_DOWN, e -> e.key().key(code).down(true));
    }

    /** Deliver one committed string without the system clipboard.
     * @param value test text
     * @throws Exception on render failure
     */
    final void type(String value) throws Exception {
        run(s -> {
            try (var stack = MemoryStack.stackPush()) {
                var event = SDL_Event.calloc(stack);
                event.type(SDL_EVENT_TEXT_INPUT).text().text(stack.UTF8(value));
                app.getAccount().workspace(event);
            }
        });
    }

    /** Focus the first exact skill filter match through native input.
     * @param filter visible skill name
     * @throws Exception on render or focus failure
     */
    final void selectSkill(String filter) throws Exception {
        open(Tool.SKILLS);
        keys(SDLK_TAB);
        event(SDL_EVENT_KEY_DOWN, e -> e.key().key(SDLK_A).down(true).mod((short) SDL_KMOD_CTRL));
        event(SDL_EVENT_KEY_UP, e -> e.key().key(SDLK_A));
        type(filter);
        keys(SDLK_TAB);
    }

    /** Select the visible resident through the surroundings tool and explicitly opt out of protection.
     * @throws Exception on a missing row, protected attack or window error
     */
    final void selectSmith() throws Exception {
        open(Tool.SURROUNDINGS);
        run(s -> {
            var body = desk().group(Tool.SURROUNDINGS).body();
            var panel = targets();
            for (int y = body.y() + 30; y < body.y() + body.height(); y += 24) {
                panel.row(body.x() + 16, y, body, false);
                if (panel.target() != null && Game.SMITH.equals(panel.target().name())) break;
            }
            if (panel.target() == null || !Game.SMITH.equals(panel.target().name()) || panel.attack() != 0)
                throw new AssertionError("protected smith");
            desk().visit().actions().perform(Tools.Action.PROTECT);
            if (panel.attack() <= 0) throw new AssertionError("smith permission");
            desk().getTools().hide(Tool.SURROUNDINGS);
            desk().releaseChanged();
        });
    }

    /** Open a tool in front and explicitly focus its body, independently of physical window focus.
     * @param tool one of the personal forms
     * @throws Exception on render failure
     */
    final void open(Tool tool) throws Exception {
        event(SDL_EVENT_WINDOW_FOCUS_GAINED, e -> { });
        run(s -> {
            var desk = desk();
            desk.visit().forms().blur();
            desk.getTools().show(tool);
            desk.releaseChanged();
            desk.focusBody(tool);
        });
    }

}
