package org.jadv.client;

import org.jadv.client.session.facade.AccountSession.Page;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.terrain.Point;
import org.lwjgl.sdl.SDL_Event;

import static org.lwjgl.sdl.SDLEvents.*;

/** JADV-87. Use the actual travel control at a local portal. */
public final class JourneyCheck extends AccountWindowCheck {
    /** Select one isolated client.
     * @param args loopback endpoint, temporary folder and role
     * @throws IllegalArgumentException without an isolated profile
     */
    private JourneyCheck(String[] args) { super(args); }

    /** Exercise both directions through the real jME interface.
     * @param args loopback endpoint, temporary folder and role
     * @throws IllegalArgumentException without an isolated profile
     */
    public static void main(String[] args) { new JourneyCheck(args).startWindow(); }

    /** Check rejection outside the portal and cross twice with the same private inventory.
     * @throws Exception on wrong visit, destination or inventory release
     */
    @Override void scenario() throws Exception {
        enter("mage");
        var before = rendered(() -> app.getAccount().getSession().world().frame().inventory());
        move(new Point(12, 15));
        cross();
        await("portal refusal", s -> s.page() == Page.WORLD && s.roster().level().equals("drachenwiese")
                && s.status().contains("Zum Übergang"));
        move(new Point(17.5, 15));
        cross();
        await("frontier arrival", s -> s.roster().level().equals("grenzland") && s.world() != null
                && desk().camera() != null && s.world().frame().inventory().equals(before));
        move(new Point(17.5, 15));
        cross();
        await("meadow arrival", s -> s.roster().level().equals("drachenwiese") && s.world() != null
                && desk().camera() != null && s.world().frame().inventory().equals(before));
        run(AccountSession::leave);
        await("departure", s -> s.page() == Page.ROSTER);
    }

    /** Stop near the crossing before the server tests contact.
     * @param spot requested destination in metres
     * @throws Exception on missing arrival
     */
    private void move(Point spot) throws Exception {
        run(s -> desk().visit().move(spot, false));
        await("portal reached", s -> s.world() != null && s.world().frame().actors().stream()
                .anyMatch(a -> a.observation() == 0 && a.target() == null
                        && Math.hypot(a.x() - spot.x(), a.y() - spot.y()) < 1));
    }

    /** Press the same view-menu controls as a player using a logical SDL pointer.
     * @throws Exception if a control is hidden or the renderer is unavailable
     */
    private void cross() throws Exception {
        event(SDL_EVENT_WINDOW_FOCUS_GAINED, e -> { });
        click(Tools.Action.VIEW);
        click(Tools.Action.JOURNEY);
    }

    /** Send a complete click at the center of the painted hit rectangle.
     * @param action visible command
     * @throws Exception if the requested control cannot be painted
     */
    private void click(Tools.Action action) throws Exception {
        run(s -> {
            var desk = desk();
            var box = desk.getControls().stream().filter(c -> c.action() == action).findFirst().orElseThrow().box();
            var settings = app.getContext().getSettings();
            float x = (box.x() + box.width() / 2f) * settings.getWindowWidth() / desk.width();
            float y = (Desk.BAR + box.y() + box.height() / 2f) * settings.getWindowHeight() / (desk.height() + Desk.BAR);
            try (var event = SDL_Event.calloc()) {
                event.type(SDL_EVENT_MOUSE_BUTTON_DOWN);
                event.button().x(x).y(y).button((byte) 1).down(true);
                app.getAccount().workspace(event);
                event.type(SDL_EVENT_MOUSE_BUTTON_UP);
                event.button().down(false);
                app.getAccount().workspace(event);
                if (action == Tools.Action.JOURNEY && s.page() != Page.BUSY)
                    throw new AssertionError(s.status().startsWith("Erst offene")
                            ? "journey busy" : "journey click absent");
                if (action == Tools.Action.VIEW && desk.popup() != Tools.Action.VIEW)
                    throw new AssertionError("view menu click absent");
            }
        });
    }
}
