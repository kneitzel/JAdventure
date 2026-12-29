package org.jadv.client.workspace;

import org.jadv.client.inventory.AccountItems;
import org.jadv.client.inventory.VisitItems;
import org.jadv.client.workspace.PlayerActions;
import org.jadv.client.workspace.tools.Tools;
import org.lwjgl.sdl.SDL_Event;

import static org.jadv.client.workspace.tools.Tools.Action.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLMouse.*;

/** One input route for the local workspace and the personal world. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
public final class DeskInput {
    /** Ordered controls and their current design bounds. */
    private final Desk desk;
    /** Capture only from a press over empty ground. */
    private boolean dragging;
    /** Modifier state for a subsequent pointer press, cleared on focus loss. */
    private boolean shiftHeld;
    /** Ground targeting modifier, valid only in the current window focus. */
    private boolean controlHeld;
    /** Previous design column for drag or movement under the pointer. */
    private double lastX = -1;
    /** Previous design row from the window top. */
    private double lastY = -1;

    /** Recognise body controls that own item keys independently of their dock.
     * @param hit frontmost control
     * @return whether this is a personal item tool
     */
    private static boolean itemTool(Desk.Control hit) {
        return hit != null && hit.action() == HANDLED && VisitItems.handles(hit.tool());
    }

    /** Resolve the active item tools once for an input event.
     * @return personal tools or null while unavailable
     */
    private AccountItems inventory() {
        var items = desk.visit == null ? null : desk.visit.items();
        return items == null ? null : items.tools();
    }

    /** End camera capture also when the native release never arrives. */
    void cancel() {
        dragging = false;
        shiftHeld = controlHeld = false;
        var items = inventory();
        if (items != null) items.cancel();
    }

    /** Dispatch a borrowed event in logical window units.
     * @param event SDL input
     * @param width logical window width
     * @param height logical window height
     * @return command left for the owner
     */
    public Tools.Action receive(SDL_Event event, int width, int height) {
        double sx = (double) desk.width / width;
        double sy = (double) (desk.height + Desk.BAR) / height;
        var actions = desk.visit == null ? null : desk.visit.actions();
        var forms = actions == null ? null : desk.visit.forms;
        switch (event.type()) {
            case SDL_EVENT_WINDOW_FOCUS_LOST, SDL_EVENT_TEXT_INPUT, SDL_EVENT_TEXT_EDITING -> {
                if (forms != null && event.type() != SDL_EVENT_WINDOW_FOCUS_LOST && forms.editing()) {
                    forms.input(event);
                    desk.dirty = true;
                    return HANDLED;
                }
                if (forms != null) forms.blur();
                if (actions != null) actions.interrupt();
                lastX = lastY = -1;
                desk.focus = null;
                desk.dirty = true;
                desk.cancel();
            }
            case SDL_EVENT_KEY_UP -> {
                controlHeld = (event.key().mod() & SDL_KMOD_CTRL) != 0;
                shiftHeld = (event.key().mod() & SDL_KMOD_SHIFT) != 0;
                if (actions != null) actions.release(event.key().key());
            }
            case SDL_EVENT_KEY_DOWN -> {
                var key = event.key();
                boolean shift = (key.mod() & SDL_KMOD_SHIFT) != 0;
                if (actions!=null && key.key()==SDLK_ESCAPE) desk.visit.items().hoverGround(-1,-1);
                shiftHeld = shift;
                controlHeld = (key.mod() & SDL_KMOD_CTRL) != 0;
                if (dragging) {
                    if (key.key() == SDLK_ESCAPE) desk.cancel();
                    return HANDLED;
                }
                if (forms != null && desk.popup == null && desk.held == null && !actions.targets().popup()
                        && desk.focus != null && desk.focus.action() == HANDLED && VisitForms.handles(desk.focus.tool())) {
                    actions.interrupt();
                    desk.dirty = true;
                    if (forms.key(desk.focus.tool(), key.key(), key.mod(), key.repeat()) || key.repeat()) return HANDLED;
                    return desk.key(key.key(), shift);
                }
                boolean alternate = actions != null && (key.mod() & SDL_KMOD_CTRL) != 0
                        && (key.mod() & (SDL_KMOD_SHIFT | SDL_KMOD_GUI | SDL_KMOD_ALT)) == 0
                        && (key.key() == SDLK_F6 || key.key() == SDLK_F7 || key.key() == SDLK_F8);
                if (desk.camera() != null && desk.popup == null && desk.held == null
                        && (alternate || (key.mod() & (SDL_KMOD_CTRL | SDL_KMOD_GUI | SDL_KMOD_ALT)) == 0 || actions != null && actions.targets().popup())
                        && gameKey(actions, key.key(), shift, key.repeat())) {
                    if (!itemTool(desk.focus) && (desk.focus == null || !VisitForms.handles(desk.focus.tool())))
                        desk.focus = null;
                    desk.dirty = true;
                    return HANDLED;
                }
                if (!key.repeat()) {
                    if (actions != null) inventory().cancel();
                    return desk.key(key.key(), shift);
                }
            }
            case SDL_EVENT_MOUSE_WHEEL -> {
                var wheel = event.wheel();
                if (desk.camera() != null && !dragging && desk.held == null && desk.popup == null) {
                    double x = wheel.mouse_x() * sx;
                    double y = wheel.mouse_y() * sy;
                    double delta = wheel.direction() == SDL_MOUSEWHEEL_FLIPPED ? -wheel.y() : wheel.y();
                    var hit = hit(x, y);
                    if (desk.meadow != null && hit.action() == HANDLED) {
                        desk.meadow.scroll(hit.tool(), -(int) Math.signum(delta));
                    } else if (actions != null && (actions.targets().popup()
                            || hit.action() == HANDLED && hit.tool() == Tools.Tool.SURROUNDINGS)) {
                        actions.targets().scroll(-(int) Math.signum(delta));
                    } else if (forms != null && hit.action() == HANDLED && VisitForms.handles(hit.tool())) {
                        forms.scroll(hit.tool(), -(int) Math.signum(delta));
                    } else if (actions != null && itemTool(hit)) {
                        desk.visit.items().scroll(hit.tool(), -(int) Math.signum(delta));
                    } else if (hit.action() == WORLD) {
                        var ground = actions == null ? desk.meadow.offers() : desk.visit.items().ground();
                        if (!ground.rotate((int) x, (int) y, -(int) Math.signum(delta))) desk.camera().zoom(delta, x, y);
                        else if (actions!=null) desk.visit.items().hoverGround((int)x,(int)y);
                    }
                    desk.dirty = true;
                }
            }
            case SDL_EVENT_MOUSE_MOTION -> {
                double x = event.motion().x() * sx;
                double y = event.motion().y() * sy;
                if (forms != null && forms.drag(desk, (int) x)) {
                    desk.dirty = true;
                } else if (dragging && desk.camera() != null) {
                    desk.camera().drag(x - lastX, y - lastY);
                    if (actions!=null) desk.visit.items().hoverGround(-1,-1);
                    desk.dirty = true;
                } else if (actions == null || !actions.targets().popup()) {
                    desk.motion((int) Math.floor(x), (int) Math.floor(y) - Desk.BAR);
                    if (actions != null) {
                        boolean over = hit(x, y).action() == WORLD;
                        desk.dirty |= actions.targets().hover(over ? (int) x : -1, over ? (int) y : -1);
                        desk.visit.items().hoverGround(over && desk.popup==null?(int)x:-1,over && desk.popup==null?(int)y:-1);
                    }
                }
                lastX = x;
                lastY = y;
            }
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                var button = event.button();
                return pointer(actions, button.button(), event.type() == SDL_EVENT_MOUSE_BUTTON_DOWN,
                        button.x() * sx, button.y() * sy, button.clicks());
            }
            default -> { }
        }
        return HANDLED;
    }

    /** Pick the topmost control using full-window design coordinates.
     * @param x design column
     * @param y design row
     * @return control in the workspace
     */
    private Desk.Control hit(double x, double y) {
        return desk.hit((int) Math.floor(x), (int) Math.floor(y) - Desk.BAR);
    }

    /** Let the popup, tools and ground each handle a complete gesture in paint order.
     * @param actions current world actions, absent for previews and invalid views
     * @param button native button
     * @param down true on press
     * @param x design column
     * @param y design row including menu
     * @param clicks SDL click count
     * @return action for the containing window
     */
    private Tools.Action pointer(PlayerActions actions, int button, boolean down, double x, double y, int clicks) {
        boolean right = button == SDL_BUTTON_RIGHT;
        if (!right && button != SDL_BUTTON_LEFT) return HANDLED;
        int col = (int) Math.floor(x);
        int row = (int) Math.floor(y) - Desk.BAR;
        if (!down) {
            if (actions != null) {
                var over = hit(x, y);
                var tool = !right && over.action() == HANDLED ? over.tool() : null;
                if (desk.visit.forms.release(desk, tool, col, row)) {
                    desk.dirty = true;
                    return HANDLED;
                }
            }
            if (right) cancel();
            else if (!dragging) {
                if (actions != null && desk.held == null && desk.popup == null) {
                    var over = hit(x, y);
                    var tool = itemTool(over) ? over.tool() : null;
                    var body = tool == null ? null : desk.group(tool).body();
                    if (inventory().release(tool, body, col, row)) {
                        desk.dirty = true;
                        return HANDLED;
                    }
                }
                return desk.release(col, row);
            }
            return HANDLED;
        }
        if (dragging || desk.held != null) return HANDLED;
        lastX = x;
        lastY = y;
        var hit = hit(x, y);
        if (desk.meadow != null && desk.camera() != null && desk.popup == null) {
            desk.dirty = true;
            if (hit.action() == WORLD) {
                if (right) dragging = true;
                else desk.meadow.ground(col, row + Desk.BAR);
                return HANDLED;
            }
            if (hit.action() == HANDLED && hit.tool() != null) {
                var body = desk.group(hit.tool()).body();
                if (body.contains(col, row)) {
                    desk.meadow.click(hit.tool(), body, col, row, right);
                    return HANDLED;
                }
            }
        }
        if (actions != null) {
            var forms = desk.visit.forms;
            if (desk.popup == null && !actions.targets().popup() && hit.action() == HANDLED
                    && VisitForms.handles(hit.tool())) {
                var body = desk.group(hit.tool()).body();
                if (body.contains(col, row)) {
                    if (forms.suspended(hit.tool())) return HANDLED;
                    inventory().cancel();
                    actions.interrupt();
                    desk.focusBody(hit.tool());
                    if (!right) forms.click(hit.tool(), body, col, row);
                    else forms.blur();
                    return HANDLED;
                }
            }
            forms.blur();
        }
        if (actions != null && desk.popup == null) {
            desk.focus = null;
            var targets = actions.targets();
            desk.dirty = true;
            var items = desk.visit.items();
            if (!targets.popup() && itemTool(hit)) {
                var body = desk.group(hit.tool()).body();
                if (body.contains(col, row)) {
                    items.click(hit.tool(), body, col, row, right);
                    return HANDLED;
                }
            }
            items.tools().cancel();
            if (targets.popup()) {
                targets.click(col, row + Desk.BAR, right);
                choice(actions);
                return HANDLED;
            }
            if (hit.action() == WORLD) {
                if (!right) items.hoverGround(-1,-1);
                if (!right && controlHeld) {
                    desk.visit.forms.getCombat().aim(desk.camera().ground(x, y));
                    return HANDLED;
                }
                if (!right && shiftHeld) {
                    desk.visit.forms.social.pin(desk.camera().ground(x, y));
                    return HANDLED;
                }
                if (!right && items.take(col, row + Desk.BAR)) return HANDLED;
                if (!right && actions.door(desk.camera(),col,row+Desk.BAR)) return HANDLED;
                var before = targets.target();
                if (targets.click(col, row + Desk.BAR, right)) {
                    actions.direct(before, right ? 0 : clicks);
                } else if (right) dragging = true;
                else desk.visit.move(desk.camera().ground(x, y), false);
                return HANDLED;
            }
            if (hit.action() == HANDLED && hit.tool() != null) {
                var body = desk.group(hit.tool()).body();
                if (body.contains(col, row)) {
                    if (hit.tool() == Tools.Tool.MAP) {
                        if (right) desk.camera().centrePlayer();
                        else desk.visit.explore(body, col, row);
                    } else if (hit.tool() == Tools.Tool.SURROUNDINGS) {
                        targets.row(col, row, body, right);
                    }
                }
            }
        }
        if (!right) desk.press(col, row);
        return HANDLED;
    }

    /** Dispatch a confirmed context action without turning a preview into an invitation.
     * @param actions current personal controls
     */
    private void choice(PlayerActions actions) {
        actions.choice();
        var observed = actions.targets().invitation();
        if (observed != null) desk.invite(observed);
        var corpse=actions.targets().loot();
        if (corpse!=null) desk.loot(corpse);
        var service=actions.targets().service();
        if (service!=null) desk.service(service);
    }

    /** Offer the key to a selection before movement and camera shortcuts.
     * @param actions current personal controls, null on the local meadow
     * @param key SDL key code
     * @param shift shift modifier
     * @param repeat native key repeat
     * @return true for a consumed event
     */
    private boolean gameKey(PlayerActions actions, int key, boolean shift, boolean repeat) {
        if (repeat && key != SDLK_UP && key != SDLK_DOWN && key != SDLK_LEFT && key != SDLK_RIGHT) return true;
        if (actions != null) {
            var targets = actions.targets();
            boolean dialog = targets.popup();
            var control = desk.focus == null ? hit(lastX, lastY) : desk.focus;
            var items = inventory();
            var visit = desk.visit.items();
            if (!dialog && itemTool(control)) {
                if (visit.key(control.tool(), key)) return true;
                if (desk.focus != null && (key == SDLK_TAB || key == SDLK_ESCAPE)) return false;
            }
            if (items.cancel()) {
                desk.dirty = true;
                if (key == SDLK_ESCAPE) return true;
            }
            if (!dialog && !shift && visit.hotkeys().key(key)) return true;
            if (targets.key(key, shift) || dialog) {
                choice(actions);
                return true;
            }
        } else if (desk.focus == null) {
            var control = hit(lastX, lastY);
            if (control.action() == HANDLED && desk.meadow.key(control.tool(), key)) return true;
        }
        int metres = shift ? 32 : 3;
        var camera = desk.camera();
        switch (key) {
            case SDLK_LEFT -> camera.pan(-metres, 0);
            case SDLK_RIGHT -> camera.pan(metres, 0);
            case SDLK_DOWN -> camera.pan(0, -metres);
            case SDLK_UP -> camera.pan(0, metres);
            case SDLK_HOME -> camera.centrePlayer();
            case SDLK_1, SDLK_2, SDLK_3, SDLK_4 -> {
                var action = switch (key) {
                    case SDLK_1 -> WALK;
                    case SDLK_2 -> RUN;
                    case SDLK_3 -> STRIKE;
                    default -> BLOCK;
                };
                if (actions == null) desk.meadow.perform(action);
                else actions.perform(action);
            }
            case SDLK_5 -> { if (actions != null) desk.visit.forms.getCombat().quick(); }
            case SDLK_C -> { if (actions != null) actions.cancelCast(); }
            case SDLK_SPACE -> { if (actions != null) actions.strike(true); }
            case SDLK_X -> { if (actions != null) actions.perform(HALT); }
            case SDLK_W -> {
                if (actions != null && hit(lastX, lastY).action() == WORLD) desk.visit.move(camera.ground(lastX, lastY), true);
            }
            default -> { return false; }
        }
        return true;
    }
}
