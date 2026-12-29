package org.jadv.client.account;

import java.awt.Graphics2D;
import java.util.List;
import java.util.Map;
import org.jadv.client.menu.Overlay;
import org.jadv.client.menu.StartMenu;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.wizard.WizardVisit;
import org.jadv.client.wizard.WizardWindow;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.DeskView;
import org.jadv.client.workspace.VisitForms;
import org.jadv.client.workspace.VisitPanel;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Vocation;
import org.lwjgl.sdl.SDL_Event;

import static org.jadv.client.account.AccountForm.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Render-thread owner of the current form, its private fields and one account connection. */
public final class AccountView implements AutoCloseable, WizardWindow.Host {
    @Override public WizardVisit beginInspection() {
        var inspection = session.wizardInspection();
        if (inspection != null) cancel();
        return inspection;
    }

    @Override public boolean ownsInspection(WizardVisit inspection) {
        return session.owns(inspection);
    }

    /** SDL handle for text services, zero in isolated input tests. */
    private final long window;
    /** Application-level session. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private final AccountSession session;
    /** Fields exist only for the lifetime of this account view. */
    private final Map<AccountForm, EntryField> fields = Map.of(
            SERVER, new EntryField(false, 2048), NAME, new EntryField(false, 128),
            PASSWORD, new EntryField(true, 256), CURRENT, new EntryField(true, 256), NEXT, new EntryField(true, 256),
            PUBLIC_NAME, new EntryField(false, 128));
    /** Last observed page. */
    private AccountSession.Page page;
    /** Visible controls and commands for this page. */
    private Screen current;
    /** Password gate used for the last screen. */
    private boolean mandatory;
    /** A single local browsing context for the current authorised server reply. */
    private CharacterPicker picker;
    /** One character's tools, owned only while the visit is active. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private Desk desk;
    /** Chosen UI percentage, independent of camera zoom. */
    private int percent = 100;
    /** Keep a rejected creation editable without carrying it across sessions. */
    private Creation submitted;

    /** Last requested form and class, to restore after a refusal.
     * @param vocation selected character class
     * @param form selected playable body form
     */
    private record Creation(Vocation vocation, BodyForm form) {}
    /** Currently displayed server response. */
    private Roster roster;
    /** Identity displayed by the last challenge, null after expiry. */
    private Hero challenge;
    /** Whether the renderer could not load its checked model. */
    private boolean unavailable;
    /** Logical width of the window. */
    private int width;
    /** Logical height of the window. */
    private int height;
    /** Pixel width of the GUI viewport. */
    private int pixelsX;
    /** Pixel height of the GUI viewport. */
    private int pixelsY;
    /** A local inspection change makes the last acknowledgement irrelevant. */
    private boolean hideStatus;
    /** Last server status. */
    private String status = "";
    /** Clear the private name when an authenticated session ends. */
    private boolean signedIn;
    /** Single focus owner. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private AccountForm focus;
    /** Pointer capture for selection or a button click. */
    private AccountForm held;
    /** Require the new page to be shown before it can act. */
    private boolean shown;
    /** Wait for a new frame after changes. */
    private boolean dirty;
    /** Whether the window receives keyboard input. */
    private boolean active = true;
    /** Logical units per design unit. */
    private float scale = 1;
    /** Design origin relative to window top. */
    private float top;

    /** Initialise the address. An explicit command line overrides local history.
     * @param window SDL handle
     * @param session fresh account session
     * @param options validated launcher hints
     */
    public AccountView(long window, AccountSession session, StartMenu.Options options) {
        this.window = window;
        this.session = session;
        fields.get(SERVER).value(options.explicitServer() || session.history().isEmpty()
                ? options.server().toString() : session.history().getFirst());
        sync();
    }

    /** Observe revocation and deadlines even when the window is minimised. */
    public void tick() {
        session.tick();
        sync();
        if (desk != null) desk.wizard(session.wizardAvailable());
    }

    /** Check whether the in-world keyboard must take precedence over model commands.
     * @return whether a personal text field owns input
     */
    public boolean editing() {
        return desk != null && desk.visit().forms().editing();
    }

    /** Invalidate pending input when changing page, including a newly mandatory password change. */
    private void sync() {
        if (page != session.page() || roster != session.roster() || challenge != session.deletion()
                || mandatory != session.mandatory()) {
            mandatory = session.mandatory();
            roster = session.roster();
            challenge = session.deletion();
            hideStatus = false;
            picker = null;
            closeDesk();
            if (session.page() == AccountSession.Page.WORLD) {
                var panel = new VisitPanel(roster);
                desk = new Desk(Tools.character(panel.hero().id(), false), panel.hero().name());
                desk.showVisit(panel);
                panel.attachForms(new VisitForms(session, window, org.jadv.protocol.model.Vocation.require(panel.hero().vocation())));
                if (width > 0 && height > 0) desk.layout(width, height, percent);
                current = null;
                submitted = null;
            } else if (session.page() == AccountSession.Page.ROSTER) {
                var retry = session.creationFailed() ? submitted : null;
                picker = new CharacterPicker(roster, challenge, retry == null ? null : retry.vocation(),
                        retry == null ? null : retry.form());
                current = picker.screen();
                submitted = null;
            } else {
                current = screen(session.page(), mandatory, !session.history().isEmpty());
                if (session.page() != AccountSession.Page.BUSY) submitted = null;
            }
            if (submitted == null && (current == null || !current.controls().contains(PUBLIC_NAME))) fields.get(PUBLIC_NAME).value("");
            clearPasswords();
            boolean returning = session.page() == AccountSession.Page.ENTRY && page != null;
            boolean ended = returning && signedIn;
            if (ended) fields.get(NAME).value("");
            var arrival = session.arrivalRecoveryAddress();
            if (returning && arrival != null) fields.get(SERVER).value(arrival.toString());
            held = null;
            shown = false;
            page = session.page();
            if (page == AccountSession.Page.ENTRY) signedIn = false;
            if (page == AccountSession.Page.ACCOUNT || desk != null) signedIn = true;
            // Never route residual password text into the visible server or name after revocation.
            select(current == null ? null : ended ? HOME : returning ? PASSWORD : current.controls().getFirst());
        }
        if (!status.equals(session.status())) {
            hideStatus = false;
            status = session.status();
            dirty = true;
        }
    }

    /** Clear all three secret fields together. */
    private void clearPasswords() {
        for (var key : List.of(PASSWORD, CURRENT, NEXT)) fields.get(key).value("");
    }

    /** Change the sole recipient of native text events.
     * @param target next visible editor or command
     */
    private void select(AccountForm target) {
        if (focus != null && fields.containsKey(focus)) fields.get(focus).focus(window, false);
        focus = target;
        if (active && focus != null && fields.containsKey(focus)) fields.get(focus).focus(window, true);
        dirty = true;
    }

    /** Map the design to logical coordinates and actual pixels.
     * @param overlay game overlay
     * @param percent workspace scale preference
     * @param w logical width
     * @param h logical height
     * @param pixelsX framebuffer width
     * @param pixelsY framebuffer height
     */
    public void resize(Overlay overlay, int w, int h, int pixelsX, int pixelsY, int percent) {
        cancel();
        width = w;
        height = h;
        this.pixelsX = pixelsX;
        this.pixelsY = pixelsY;
        this.percent = percent;
        if (desk == null) place(overlay);
        else {
            desk.layout(w, h, percent);
            shown = false;
        }
        dirty = true;
    }

    /** Reposition when either the page or the available screen changes.
     * @param overlay game overlay
     */
    private void place(Overlay overlay) {
        int area = area();
        float required = area == WIDTH ? 550f : area;
        scale = Math.min(height / (float) HEIGHT, width / required);
        top = (height - HEIGHT * scale) / 2;
        overlay.getPanel().setLocalScale(area * scale * pixelsX / width, HEIGHT * scale * pixelsY / height, 1);
        overlay.getPanel().setLocalTranslation(0, top * pixelsY / height, 0);
    }

    /** Fit the controls in a compact panel during play.
     * @return texture width in design units
     */
    private int area() {
        return picker == null ? WIDTH : CharacterPicker.WIDTH;
    }

    /** Drop an unfinished gesture before a mode switch. */
    public void cancel() {
        held = null;
        if (desk != null) {
            desk.visit().forms().blur();
            desk.clearFocus();
            if (desk.visit().actions() != null) desk.visit().actions().interrupt();
            desk.redraw();
            desk.cancel();
        }
    }

    /** Save only the preferred layout, never personal map or camera contents. */
    private void closeDesk() {
        if (desk == null) return;
        cancel();
        if (!desk.getTools().save()) System.err.println("Anordnung konnte nicht gespeichert werden.");
        desk = null;
    }

    /** Route only events for a rendered personal workspace.
     * @param event borrowed native event
     * @return remaining window command
     */
    public Tools.Action workspace(SDL_Event event) {
        if (event.type() == SDL_EVENT_WINDOW_FOCUS_LOST || event.type() == SDL_EVENT_WINDOW_FOCUS_GAINED) {
            active = event.type() == SDL_EVENT_WINDOW_FOCUS_GAINED;
            cancel();
        }
        if (!shown || !active || desk == null) return Tools.Action.HANDLED;
        var action = desk.getInput().receive(event, width, height);
        if (action == Tools.Action.JOURNEY || action == Tools.Action.RETURN) {
            cancel();
            session.journey(action == Tools.Action.RETURN);
            sync();
            return Tools.Action.HANDLED;
        }
        if (action == Tools.Action.LEAVE) {
            cancel();
            session.leave();
            sync();
            return Tools.Action.HANDLED;
        }
        return action;
    }

    /** Draw a fresh form only after input or a session transition.
     * @param overlay game overlay
     * @param preview independent character camera
     * @param world personal scene, only active with an authorised view
     */
    public void display(Overlay overlay, HumanPreview preview, PersonalScene world) {
        if (desk != null) {
            preview.hide();
            if (!shown) {
                world.hide();
                overlay.getPanel().setLocalScale(pixelsX, pixelsY, 1);
                overlay.getPanel().setLocalTranslation(0, 0, 0);
            }
            desk.visit().display(desk, session, world, pixelsX, pixelsY);
            if (desk.dirty() || !shown) {
                overlay.draw(desk.width(), desk.height() + Desk.BAR, new DeskView(desk)::draw);
                desk.painted();
            }
            shown = true;
            return;
        }
        world.hide();
        if (dirty) place(overlay);
        if (picker != null && picker.visible()) {
            if (!shown) preview.hide();
            preview.show(pixelsX, pixelsY, 575 * scale / width, 955 * scale / width,
                    1 - (top + 372 * scale) / height, 1 - (top + 22 * scale) / height,
                    picker.look());
            if (preview.isUnavailable() != unavailable) {
                unavailable = preview.isUnavailable();
                dirty = true;
            }
        } else preview.hide();
        if (dirty) overlay.draw(area(), HEIGHT, this::paint);
    }

    /** Draw the same form for a frame and for headless tests.
     * @param g game graphics in design units
     */
    public void paint(Graphics2D g) {
        background(g, current.title(), session, rejected() ? "Eingabe zu lang oder mehrzeilig. Bitte korrigieren."
                : hideStatus ? "" : status);
        if (picker != null) picker.draw(g, unavailable);
        for (var item : current.controls()) {
            String caption = picker == null ? item.label : picker.caption(item);
            item.draw(g, fields.get(item), caption, active && item == focus, current.controls().contains(RECENT));
        }
        dirty = false;
        shown = true;
    }

    /** Check whether submission is safe.
     * @return whether a visible field rejected a paste or a keystroke */
    private boolean rejected() {
        return current.controls().stream().anyMatch(key -> fields.containsKey(key) && fields.get(key).rejected());
    }

    /** Route an SDL event without passing unused events to the underlying menu.
     * @param event borrowed event
     * @return true to leave account access
     */
    public boolean receive(SDL_Event event) {
        int type = event.type();
        if (type == SDL_EVENT_WINDOW_FOCUS_LOST || type == SDL_EVENT_WINDOW_FOCUS_GAINED) {
            held = null;
            active = type == SDL_EVENT_WINDOW_FOCUS_GAINED;
            if (focus != null && fields.containsKey(focus)) fields.get(focus).focus(window, active);
            dirty = true;
        }
        if (!active || !shown) return false;
        switch (type) {
            case SDL_EVENT_KEY_DOWN -> {
                return key(event.key().key(), event.key().mod(), event.key().repeat());
            }
            case SDL_EVENT_TEXT_INPUT, SDL_EVENT_TEXT_EDITING -> {
                if (focus != null && fields.containsKey(focus)) {
                    if (type == SDL_EVENT_TEXT_INPUT) input(event.text().textString(), true);
                    else input(event.edit().textString(), false);
                }
            }
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                var button = event.button();
                if (button.button() == 1) return pointer(button.x(), button.y(), button.down());
            }
            case SDL_EVENT_MOUSE_MOTION -> {
                if (held != null && fields.containsKey(held)) {
                    fields.get(held).drag((int) (event.motion().x() / scale) - held.left());
                    dirty = true;
                }
            }
            default -> { }
        }
        return false;
    }

    /** Process native text only at the focused field.
     * @param value SDL text
     * @param commit whether the input method has confirmed the characters
     */
    public void input(String value, boolean commit) {
        var field = fields.get(focus);
        if (!shown || field == null) return;
        if (commit) {
            field.text(value);
            if (focus == SERVER) clearPasswords();
        } else field.editing(value);
        dirty = true;
    }

    /** Avoid interpreting a composition confirmation as an account action.
     * @param key SDL key code
     * @param mod SDL modifier mask
     * @param repeat automatic repeat
     * @return true to leave account access
     */
    public boolean key(int key, int mod, boolean repeat) {
        held = null;
        if (!shown) return false;
        var field = fields.get(focus);
        boolean painted = !dirty;
        dirty = true;
        if (field != null && field.composing()) {
            if (key == SDLK_ESCAPE) field.key(key, mod);
            return false;
        }
        if ((mod & (SDL_KMOD_CTRL | SDL_KMOD_GUI | SDL_KMOD_ALT)) == 0) {
            boolean shift = (mod & SDL_KMOD_SHIFT) != 0;
            switch (key) {
                case SDLK_TAB, SDLK_UP, SDLK_DOWN -> {
                    int delta = key == SDLK_UP || key == SDLK_TAB && shift ? -1 : 1;
                    var controls = current.controls();
                    select(controls.get(Math.floorMod(controls.indexOf(focus) + delta, controls.size())));
                    return false;
                }
                case SDLK_LEFT, SDLK_RIGHT -> {
                    if (picker != null && field == null) {
                        if (focus == PREVIOUS || focus == FORWARD) adjust(key == SDLK_RIGHT ? FORWARD : PREVIOUS, 1);
                        else if (focus == CLASS || focus == FORM || focus == QUALITY || CharacterPicker.PREVIEW.contains(focus)) {
                            adjust(focus, key == SDLK_RIGHT ? 1 : -1);
                        }
                        return false;
                    }
                }
                case SDLK_ESCAPE -> {
                    if (repeat) return false;
                    return choose(current.escape());
                }
                case SDLK_RETURN, SDLK_KP_ENTER -> {
                    if (repeat || shift || (focus == TAKEOVER || focus == DELETE || focus == CREATE
                            || focus == JOIN || focus == ADOPT) && !painted) return false;
                    if (focus == SERVER) select(NAME);
                    else if (focus == NAME) select(PASSWORD);
                    else if (focus == CURRENT) select(NEXT);
                    else if (focus == PUBLIC_NAME) select(CLASS);
                    else return choose(focus == PASSWORD ? SIGN_IN : focus == NEXT ? CHANGE : focus);
                    return false;
                }
                default -> { }
            }
        }
        if (field != null) {
            String address = focus == SERVER ? field.value() : null;
            field.key(key, mod);
            if (address != null && !address.equals(field.value())) clearPasswords();
        }
        return false;
    }

    /** Keep input-method shortcuts in the active field.
     * @return whether the focused field has unfinished composition
     */
    public boolean composing() {
        return focus != null && fields.containsKey(focus) && fields.get(focus).composing();
    }

    /** Select text or activate a button on matched press and release.
     * @param x window column
     * @param y window row
     * @param down button state
     * @return true to leave account access
     */
    public boolean pointer(float x, float y, boolean down) {
        if (!shown || composing()) return false;
        int column = (int) Math.floor(x / scale);
        int row = (int) Math.floor((y - top) / scale);
        var hit = current.controls().stream().filter(item -> item.hit(column, row, current.controls().contains(RECENT)))
                .findFirst().orElse(null);
        var pressed = held;
        held = null;
        if (hit == null) return false;
        if (down) {
            held = hit;
            select(hit);
            if (fields.containsKey(hit)) fields.get(hit).press(column - hit.left());
        } else if (hit == pressed && !fields.containsKey(hit)) return choose(hit);
        return false;
    }

    /** Execute a command once and retire all completed password entries.
     * @param action visible command
     * @return true to leave account access
     */
    private boolean choose(AccountForm action) {
        if (picker != null && adjust(action, 1)) return false;
        switch (action) {
            case HOME -> { return true; }
            case RECENT -> {
                var entries = session.history();
                int index = entries.indexOf(fields.get(SERVER).value());
                fields.get(SERVER).value(entries.get((index + 1) % entries.size()));
                select(SERVER);
            }
            case SIGN_IN, REGISTER -> {
                if (rejected()) return false;
                session.enter(fields.get(SERVER).value(), fields.get(NAME).value(),
                        fields.get(PASSWORD).value(), action == REGISTER);
            }
            case CHANGE -> {
                if (rejected()) return false;
                session.change(fields.get(CURRENT).value(), fields.get(NEXT).value());
            }
            case HEROES -> session.list();
            case REFRESH -> session.list();
            case CHOOSE -> session.select(picker.hero().id());
            case JOIN -> session.join("");
            case ADOPT -> session.join(picker.vocation().key());
            case REMOVE -> session.prepareDelete(picker.hero().id());
            case KEEP -> session.keep();
            case DELETE -> session.delete();
            case CREATE -> {
                if (rejected()) return false;
                submitted = new Creation(picker.vocation(), picker.form());
                session.create(fields.get(PUBLIC_NAME).value(), submitted.form().race(),
                        submitted.vocation().key(), submitted.form());
            }
            case BACK -> session.back();
            case LOGOUT -> session.logout();
            case TAKEOVER -> session.takeover();
            case TRAVEL -> session.confirmTrip();
            case CANCEL -> session.cancel();
            default -> throw new IllegalStateException("Kein Kontobefehl");
        }
        clearPasswords();
        dirty = true;
        sync();
        return false;
    }

    /** Apply a local change and suppress input across a transition until shown.
     * @param action visible local action
     * @param delta cyclic direction
     * @return whether the action required no network request
     */
    private boolean adjust(AccountForm action, int delta) {
        if (!picker.adjust(action, delta)) return false;
        current = picker.screen();
        if (action == NEW || action == TRAIN || action == DISCARD) {
            fields.get(PUBLIC_NAME).value("");
            hideStatus = true;
            shown = false;
            select(current.controls().getFirst());
        } else if (action == FORWARD || action == PREVIOUS) {
            hideStatus = true;
            shown = false;
        }
        dirty = true;
        return true;
    }

    /** Check clearing without reading secrets out of the form.
     * @return whether any password editor holds a committed value */
    public boolean hasPassword() {
        return !fields.get(PASSWORD).value().isEmpty() || !fields.get(CURRENT).value().isEmpty()
                || !fields.get(NEXT).value().isEmpty();
    }

    /** Inspect the private name before submission.
     * @return the editable account identifier, never the password */
    public String name() {
        return fields.get(NAME).value();
    }

    /** Release the connection and stop text input before returning to the start menu. */
    @Override public void close() {
        if (focus != null && fields.containsKey(focus)) fields.get(focus).focus(window, false);
        clearPasswords();
        closeDesk();
        session.close();
    }
}
