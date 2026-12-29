package org.jadv.client.wizard;

import java.io.IOException;
import org.jadv.client.window.GameWindow;
import org.lwjgl.sdl.SDL_Event;

/** Coordinates the native surface with one privileged release on the account's existing connection. */
public final class WizardWindow implements AutoCloseable {
    /** Access to an authorised visit, independent of the account controls. */
    public interface Host {
        /** @return an inspection for the current visit or null when unavailable */
        WizardVisit beginInspection();
        /** @param inspection visit being displayed
         * @return whether its permissions still match the active account */
        boolean ownsInspection(WizardVisit inspection);
    }

    /** Main window whose original mode can be restored. */
    private final GameWindow game;
    /** Original inspection, retained briefly for ordered shutdown after the native view closes. */
    private WizardVisit visit;
    /** Visible native window, present only after an authorised enable reply. */
    private WizardSurface surface;
    /** Local close has already withdrawn the presentation. */
    private boolean retiring;

    /** Bind to the game window without opening a native window.
     * @param game primary native window
     */
    public WizardWindow(GameWindow game) {
        this.game = game;
    }

    /** Determine whether a borrowed event belongs to the currently live map.
     * @param window SDL event window identity
     * @return true only while that separate window exists
     */
    public boolean owns(int window) { return surface != null && window == surface.id(); }

    /** Open or close on a deliberate request from the playing workspace.
     * @param account active game session
     */
    public void toggle(Host account) {
        if (visit != null) {
            if (!retiring) requestClose();
            return;
        }
        visit = account.beginInspection();
    }

    /** Honour a local close request without bypassing a draft decision.
     * @return whether the game can proceed after closing the wizard window
     */
    public boolean requestClose() {
        if (surface != null && !surface.requestClose()) return false;
        withdraw(true);
        return true;
    }

    /** Deliver map-specific input without also offering it to the game.
     * @param event event belonging to the map
     * @param account owning playing workspace
     */
    public void receive(SDL_Event event, Host account) {
        if (account == null || !account.ownsInspection(visit)) {
            withdraw(false);
        } else if (surface.receive(event, visit)) {
            withdraw(true);
        }
    }

    /** Process admission and revocation before preparing any graphical frames.
     * @param account current account view, if any
     * @param now monotonic time
     */
    public void update(Host account, long now) {
        if (visit == null) return;
        if (!retiring && (account == null || !account.ownsInspection(visit))) withdraw(false);
        visit.tick(now);
        if (visit.isFinished()) {
            withdraw(false);
            visit = null;
            retiring = false;
        } else if (!retiring && visit.getMap() != null) {
            if (surface == null) open();
            if (surface != null) surface.update(now, game);
        } else if (!retiring && surface != null) {
            withdraw(false);
        }
    }

    /** Create the authorized surface after reading only this character's preferences. */
    private void open() {
        var saved = WizardPreference.read(visit.file, visit.getMap());
        var canvas = new WizardCanvas(visit, saved);
        var bounds = game.inspectionBounds(saved.bounds());
        try {
            surface = new WizardSurface(canvas, bounds);
        } catch (IllegalStateException unavailable) {
            System.err.println("Magierfenster konnte nicht geöffnet werden.");
            withdraw(false);
        }
    }

    /** Render independently while the main world keeps its ordinary frame sequence.
     * @param account current account view, if any
     */
    public void render(Host account) {
        if (surface == null) return;
        if (account == null || !account.ownsInspection(visit) || !surface.render(visit, game.scale())) {
            withdraw(false);
        }
    }

    /** Close the surface immediately and let the existing account send its ordered disable.
     * @param remember whether the currently authorised user closed it deliberately
     */
    void withdraw(boolean remember) {
        if (!retiring && visit != null) {
            visit.close();
            retiring = true;
        }
        if (surface != null) {
            var closing = surface;
            surface = null;
            var saved = remember && visit.current() ? closing.preference() : null;
            closing.close();
            game.inspectionClosed();
            if (saved != null) {
                try {
                    saved.save(visit.file);
                } catch (IOException unavailable) {
                    System.err.println("Magieransicht konnte nicht gespeichert werden.");
                }
            }
        } else game.inspectionClosed();
    }

    /** Dispose the native surface before the account and engine shut down. */
    @Override public void close() {
        withdraw(true);
        visit = null;
        retiring = false;
    }
}
