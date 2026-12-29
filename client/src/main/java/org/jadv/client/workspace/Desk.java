package org.jadv.client.workspace;

import java.util.ArrayList;
import java.util.List;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.inventory.VisitItems;
import org.jadv.client.meadow.MeadowPanel;
import org.jadv.client.render.quality.AnimationQuality;
import org.jadv.client.render.quality.ModelQuality;
import org.jadv.client.workspace.tools.Tools.Action;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Dock;
import org.jadv.client.workspace.tools.Tools.Group;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.client.workspace.tools.Tools;

import static org.jadv.client.workspace.tools.Tools.TITLE;
import static org.lwjgl.sdl.SDLKeycode.*;

/** One character's tools. Coordinates start at the top left below the fixed menu bar. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PUBLIC)
public final class Desk implements MeadowPanel.Viewport {
    /** Height reserved above the tool area. */
    public static final int BAR = Tools.BAR;
    /** Width of an edge drop zone. */
    private static final int SNAP = 24;
    /** Drawing and input share the same ordered hit rectangles.
     * @param action command
     * @param tool related tool or null
     * @param box rectangle relative to the workspace
     * @param label visible text
     */
    public record Control(Action action, Tool tool, Box box, String label) {}

    /** Pointer capture and event routing shared by the preview and live workspace. */
    @lombok.Getter
    private final DeskInput input = new DeskInput(this);
    /** Most recent live server advertisement for the existing account visit. */
    private boolean wizard;
    /** Personal display during a world visit, absent in the meadow preview. */
    VisitPanel visit;

    /** @return personal display during a world visit, absent in the meadow preview */
    public VisitPanel visit() { return visit; }

    /** @param value personal display during a world visit, absent in the meadow preview */
    public void showVisit(VisitPanel value) { visit=value; }
    /** One local game with the JSON protocol, never present in an account visit. */
    MeadowPanel meadow;

    /** @return one local game with the JSON protocol, never present in an account visit */
    public MeadowPanel meadow() { return meadow; }

    /** @param value one local game with the JSON protocol, never present in an account visit */
    public void showMeadow(MeadowPanel value) { meadow=value; }
    /** Gestures available on the local server. */
    private static final List<Action> LOCAL_ORDER = List.of(Action.WALK, Action.RUN, Action.STRIKE, Action.BLOCK);
    /** Visible order of ordinary commands in either layout. */
    private static final List<Action> COMMAND_ORDER = List.of(Action.WALK, Action.RUN, Action.SPRINT,
            Action.STRIKE, Action.BLOCK, Action.HALT, Action.PROTECT);
    /** Full width including gaps and space for the protection switch. */
    private static final int STRIP = 700;
    /** Current model, separate from game data. */
    @lombok.Getter
    private final Tools tools;
    /** Displayed local name. */
    @lombok.Getter
    private final String name;
    /** Controls in paint order. */
    @lombok.Getter
    private final List<Control> controls = new ArrayList<>();
    /** Logical width. */
    int width;

    /** @return logical width */
    public int width() { return width; }
    /** Logical height excluding the bar. */
    int height;

    /** @return logical height excluding the bar */
    public int height() { return height; }
    /** Current open menu. */
    Action popup;

    /** @return current open menu */
    public Action popup() { return popup; }
    /** Focused control. */
    Control focus;

    /** @return focused control */
    public Control focus() { return focus; }

    /** Release keyboard focus when leaving a form. */
    public void clearFocus() { focus=null; }
    /** Origin of a possible drag. */
    Control held;

    /** @return origin of a possible drag */
    public Control held() { return held; }
    /** Pointer at press. */
    private int startX;
    /** Pointer at press. */
    private int startY;
    /** Current drag location. */
    int pointerX;
    /** Current drag location. */
    int pointerY;
    /** Preview shown only after a drag threshold. */
    Box preview;

    /** @return preview shown only after a drag threshold */
    public Box preview() { return preview; }
    /** Last requested scale. */
    private int percent;
    /** Persisted model quality shown in the options menu. */
    private ModelQuality modelQuality = ModelQuality.BALANCED;
    /** Active label for the independent pose profile. */
    private AnimationQuality animationQuality = AnimationQuality.BALANCED;
    /** Local automation toggle displayed in the options menu. */
    private boolean graphicsAuto = true;
    /** Latest short diagnostic report, available only when requested. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent = true)
    private List<String> diagnostics = List.of();
    /** Rebuild the overlay after a visual change. */
    boolean dirty = true;

    /** @return rebuild the overlay after a visual change */
    public boolean dirty() { return dirty; }

    /** Acknowledge the last completed paint. */
    public void painted() { dirty=false; }

    /** Adapt the design dimensions to the window and keep the menu accessible.
     * @param w logical width
     * @param h logical height
     * @param scale chosen percentage
     */
    public void layout(int w, int h, int scale) {
        double effective = Math.min(scale / 100.0, Math.min(w / 480.0, h / (300.0 + BAR)));
        width = (int) Math.round(w / effective);
        height = (int) Math.round(h / effective) - BAR;
        percent = scale;
        cancel();
        if (visit != null && visit.forms != null) visit.forms.blur();
        tools.layout(width, height);
        rebuild();
    }

    /** Refresh the options label when the window uses a new profile.
     * @param current active model quality
     */
    public void modelQuality(ModelQuality current) {
        if (modelQuality == current) return;
        modelQuality = current;
        if (popup == Action.OPTIONS) rebuild();
    }

    /** Refresh the options label when the window uses a new pose cadence.
     * @param current active animation quality
     */
    public void animationQuality(AnimationQuality current) {
        if (animationQuality == current) return;
        animationQuality = current;
        if (popup == Action.OPTIONS) rebuild();
    }

    /** Reflect the saved automation toggle in the options menu.
     * @param enabled user preference
     */
    public void graphicsAuto(boolean enabled) {
        if (graphicsAuto == enabled) return;
        graphicsAuto = enabled;
        if (popup == Action.OPTIONS) rebuild();
    }

    /** Refresh the visible diagnostic dock without rebuilding other controls.
     * @param report latest bounded graph and adjustment facts
     */
    public void diagnostics(List<String> report) {
        if (diagnostics.equals(report)) return;
        diagnostics = report;
        dirty = true;
    }

    /** Retrieve current visible placement.
     * @param tool active tab
     * @return its group
     * @throws java.util.NoSuchElementException if the tool is inactive
     */
    public Group group(Tool tool) {
        return tools.groups().stream().filter(g -> g.active() == tool).findFirst().orElseThrow();
    }

    /** Shared camera operations work on either kind of admitted player.
     * @return the active camera or null outside the scene
     */
    public CameraRig camera() {
        if (meadow != null) return meadow.camera();
        return visit == null ? null : visit.camera();
    }

    /** Choose the width of the actions for the active protocol.
     * @return required design units
     */
    private int strip() {
        return meadow == null ? STRIP : LOCAL_ORDER.size() * 92;
    }

    /** Populate the shared control list. */
    private void rebuild() {
        dirty = true;
        controls.clear();
        focus = null;
        controls.add(new Control(Action.VIEW, null, new Box(8, -BAR, 90, BAR), "Ansicht"));
        controls.add(new Control(Action.OPTIONS, null, new Box(102, -BAR, 122, BAR), "Oberfläche"));
        if (visit != null || meadow != null) {
            controls.add(new Control(Action.CENTRE, null, new Box(width - 245, -BAR, 110, BAR), "Zentrieren"));
            controls.add(new Control(Action.LEAVE, null, new Box(width - 135, -BAR, 135, BAR), "Welt verlassen"));
        } else controls.add(new Control(Action.LEAVE, null, new Box(width - 95, -BAR, 90, BAR), "Zurück"));
        if (camera() != null) {
            var b = tools.world();
            if (b.width() >= strip()) commands(false);
            else controls.add(new Control(Action.COMMANDS, null,
                    new Box(b.x() + 8, b.y() + b.height() - 38, 112, 34), "Aktionen"));
        }
        for (Group group : tools.groups()) {
            var b = group.box();
            var tab = group.active();
            controls.add(new Control(Action.HANDLED, tab, b, ""));
            int right = b.x() + b.width();
            int y = b.y();
            int x = right - 26;
            controls.add(new Control(Action.HIDE, tab, new Box(x, y, 26, TITLE), "×"));
            controls.add(new Control(Action.FOLD, tab, new Box(x -= 26, y, 26, TITLE), group.collapsed() ? "+" : "−"));
            controls.add(new Control(Action.OPACITY, tab, new Box(x -= 26, y, 26, TITLE), "%"));
            if (group.tabs().size() > 1) {
                x -= 24;
                controls.add(new Control(Action.NEXT, tab, new Box(x, y, 24, TITLE), "›"));
            }
            controls.add(new Control(Action.MOVE, tab, new Box(b.x(), y, x - b.x(), TITLE), tab.label()));
            if (!group.collapsed()) {
                int gripY = y + b.height() - 22;
                Control grip = switch (group.dock()) {
                    case BOTTOM -> new Control(Action.SIZE, tab, new Box(b.width() / 2 - 16, y, 32, TITLE), "↕");
                    case RIGHT -> new Control(Action.SIZE, tab, new Box(b.x(), gripY, 22, 22), "◣");
                    default -> new Control(Action.SIZE, tab, new Box(right - 22, gripY, 22, 22), "◢");
                };
                controls.add(grip);
            }
        }
        if (popup == null) return;
        int first = controls.size();
        if (popup == Action.COMMANDS) {
            commands(true);
        } else if (popup == Action.VIEW) {
            var tabs = Tool.values();
            int rows = 6;
            int choices = tabs.length + (visit == null ? 0 : visit.returnEnabled() ? 2 : 1);
            int columns = Math.max(3, (choices + rows - 1) / rows);
            int column = Math.min(165, (width - 16) / columns);
            for (Tool tool : tabs) {
                if (!tools.supports(tool)) continue;
                int i = tool.ordinal();
                String title = visit != null && tool == Tool.EVENTS ? "Kampfprotokoll" : tool.label();
                String label = active(tool) ? "✓  " + title : title;
                controls.add(new Control(Action.SHOW, tool, new Box(8 + i / rows * column, i % rows * 36, column, 36), label));
            }
            if (visit != null) {
                int i = tabs.length;
                controls.add(new Control(Action.JOURNEY, null,
                        new Box(8 + i / rows * column, i % rows * 36, column, 36), "Reisen"));
                if (visit.returnEnabled()) {
                    int exit=i+1;
                    controls.add(new Control(Action.RETURN,null,
                            new Box(8+exit/rows*column,exit%rows*36,column,36),"Instanz verlassen"));
                }
            }
        } else {
            addOption(Action.SMALLER, 0, "UI −     " + percent + " %");
            addOption(Action.LARGER, 1, "UI +");
            addOption(Action.FULLSCREEN, 2, "Vollbild   Alt+Enter");
            addOption(Action.RESET, 3, "Standardlayout");
            addOption(Action.LEGACY, 4, "Alte Anordnungen");
            addOption(Action.MODEL_QUALITY, 5, "Modellqualität · " + modelQuality.getLabel());
            addOption(Action.ANIMATION_QUALITY, 6, "Animationsqualität · " + animationQuality.getLabel());
            addOption(Action.GRAPHICS_AUTO, 7, graphicsAuto ? "Grafikautomatik · An" : "Grafikautomatik · Aus");
            if (wizard) addOption(Action.WIZARD, controls.size() - first, "Magierkarte   F10");
        }
        focus = controls.get(first);
    }

    /** Rebuild the toolbar on admission and withdrawal, including a gap within the same visit. */
    public void releaseChanged() {
        cancel();
        popup = null;
        rebuild();
    }

    /** Reflect a current authority advertisement in the window options.
     * @param available whether the server currently offers the wizard inspection
     */
    public void wizard(boolean available) {
        if (wizard == available) return;
        wizard = available;
        if (popup == Action.OPTIONS) rebuild();
    }

    /** Put the same set of commands in a bottom strip or one narrow menu.
     * @param compact show one button per line
     * @throws IllegalStateException if the command list contains an unknown control
     */
    private void commands(boolean compact) {
        var world = tools.world();
        int left = compact ? 8 : world.x() + (world.width() - strip()) / 2;
        var order = meadow == null ? COMMAND_ORDER : LOCAL_ORDER;
        for (int i = 0; i < order.size(); i++) {
            Action action = order.get(i);
            String text = switch (action) {
                case WALK -> "1 Gehen";
                case RUN -> "2 Laufen";
                case SPRINT -> "Sprint";
                case STRIKE -> "3 Angriff";
                case BLOCK -> "4 Block";
                case HALT -> "Stopp";
                case PROTECT -> visit.actions().targets().protect() ? "NPC-Schutz an" : "NPC-Schutz aus";
                default -> throw new IllegalStateException("Fehlende Spielaktion");
            };
            var box = compact ? new Box(left, 36 * i, 175, 36)
                    : new Box(left + 92 * i, world.y() + world.height() - 38, i == 6 ? 143 : 90, 34);
            controls.add(new Control(action, null, box, text));
        }
    }

    /** Add one settings command.
     * @param action command
     * @param index row
     * @param text visible label
     */
    private void addOption(Action action, int index, String text) {
        controls.add(new Control(action, null, new Box(102, index * 36, 210, 36), text));
    }

    /** Limit keyboard navigation to available controls.
     * @param control candidate
     * @return whether the control can receive focus
     */
    private boolean eligible(Control control) {
        if (COMMAND_ORDER.contains(control.action())) return popup == null || popup == Action.COMMANDS;
        return switch (control.action()) {
            case HANDLED -> popup == null && visit != null && (VisitItems.handles(control.tool()) || VisitForms.handles(control.tool()))
                    && !group(control.tool()).collapsed();
            case SIZE, MOVE -> false;
            case SHOW, JOURNEY, RETURN, SMALLER, LARGER, FULLSCREEN, RESET, LEGACY, MODEL_QUALITY, ANIMATION_QUALITY, GRAPHICS_AUTO -> true;
            default -> popup == null;
        };
    }

    /** Pick the uppermost control. Only indicators have no target.
     * @param x design column
     * @param y design row below menu
     * @return active control, background, or world
     */
    public Control hit(int x, int y) {
        for (var c : controls.reversed()) {
            if (c.box().contains(x, y) && (popup == null || eligible(c) || y < 0)) return c;
        }
        Action action = popup != null ? Action.DISMISS : tools.world().contains(x, y) ? Action.WORLD : Action.HANDLED;
        return new Control(action, null, tools.world(), "");
    }

    /** Start tracking a pointer.
     * @param x design column
     * @param y row below the menu
     */
    void press(int x, int y) {
        cancel();
        held = hit(x, y);
        startX = x;
        startY = y;
    }

    /** Draw a tentative position without changing the saved layout.
     * @param x design column
     * @param y row below the menu
     */
    void motion(int x, int y) {
        if (held == null) {
            var target = hit(x, y);
            if (focus != null && focus.action() == Action.HANDLED && VisitForms.handles(focus.tool())) return;
            Control next = eligible(target) && controls.contains(target)
                    && !(target.action() == Action.HANDLED && VisitForms.handles(target.tool())) ? target : null;
            if (focus != next) {
                focus = next;
                dirty = true;
            }
            return;
        }
        if (held.action() != Action.MOVE && held.action() != Action.SIZE) return;
        int dx = x - startX;
        int dy = y - startY;
        if (preview == null && Math.abs(dx) + Math.abs(dy) < 4) return;
        Group source = group(held.tool());
        var b = source.box();
        pointerX = x;
        pointerY = y;
        if (held.action() == Action.MOVE) {
            preview = new Box(b.x() + dx, b.y() + dy, b.width(), b.height());
        } else {
            int w = Math.max(Tools.MIN_WIDTH, b.width() + (source.dock() == Dock.RIGHT ? -dx : dx));
            int h = Math.max(Tools.MIN_HEIGHT, b.height() + (source.dock() == Dock.BOTTOM ? -dy : dy));
            preview = switch (source.dock()) {
                case FREE -> new Box(b.x(), b.y(), w, h);
                case LEFT -> new Box(b.x(), b.y(), w, b.height());
                case RIGHT -> new Box(width - w, b.y(), w, b.height());
                case BOTTOM -> new Box(0, height - h, b.width(), h);
            };
        }
        dirty = true;
    }

    /** Finish or discard a click or drag.
     * @param x design column
     * @param y row below the menu
     * @return command for the window owner
     */
    Action release(int x, int y) {
        if (held == null) return Action.HANDLED;
        motion(x, y);
        Control source = held;
        Box target = preview;
        cancel();
        if (target == null) return source.equals(hit(x, y)) ? activate(source) : Action.HANDLED;
        if (x < 0 || x >= width || y < 0 || y >= height) return Action.HANDLED;
        if (source.action() == Action.SIZE) tools.resize(source.tool(), target.width(), target.height());
        else drop(source.tool(), x, y, target);
        rebuild();
        return Action.HANDLED;
    }

    /** A tab can enter an existing stack, an edge dock or a floating position.
     * @param tab source
     * @param x pointer column
     * @param y pointer row
     * @param target proposed floating placement
     */
    private void drop(Tool tab, int x, int y, Box target) {
        for (Group other : tools.groups().reversed()) {
            Box b = other.box();
            if (other.active() == tab || !b.contains(x, y)) continue;
            if (y < b.y() + TITLE) {
                tools.join(tab, other.active());
                return;
            }
            break;
        }
        if (x < SNAP) tools.dock(tab, Dock.LEFT);
        else if (x >= width - SNAP) tools.dock(tab, Dock.RIGHT);
        else if (y >= height - SNAP) tools.dock(tab, Dock.BOTTOM);
        else tools.move(tab, target.x(), target.y());
    }

    /** Release input capture without committing any tentative operation. */
    public void cancel() {
        input.cancel();
        if (preview != null) dirty = true;
        held = null;
        preview = null;
    }

    /** Focus the displayed body after explicit keyboard or pointer selection.
     * @param tool selected tab
     */
    public void focusBody(Tool tool) {
        focus = controls.stream().filter(c -> c.action() == Action.HANDLED && c.tool() == tool)
                .filter(this::eligible).findFirst().orElse(null);
        dirty = true;
    }

    /** Open the group form for confirmation of a personally identified player.
     * @param observed personally identified player
     */
    public void invite(org.jadv.protocol.message.Actor observed) {
        tools.show(Tool.GROUP);
        rebuild();
        focusBody(Tool.GROUP);
        visit.actions().interrupt();
        visit.forms.suggest(observed);
    }

    /** @param observed personally selected defeated actor */
    void loot(org.jadv.protocol.message.Actor observed) {
        if (!visit.actions().inspectCorpse(observed)) return;
        tools.show(Tool.LOOT);
        rebuild();
        focusBody(Tool.LOOT);
    }

    /** @param observed personally selected cook or merchant */
    void service(org.jadv.protocol.message.Actor observed) {
        var tool=observed.serviceRole()==org.jadv.protocol.message.Actor.ServiceRole.COOK?Tool.STORY:Tool.MARKET;
        visit.actions().openService(observed);
        tools.show(tool);
        rebuild();
        focusBody(tool);
    }

    /** Resolve menu traversal or dismiss the top interaction.
     * @param key SDL key code
     * @param shift reverse tab order
     * @return command for the window owner
     */
    Action key(int key, boolean shift) {
        if (key == SDLK_ESCAPE) {
            if (held != null) cancel();
            else if (popup != null) {
                popup = null;
                rebuild();
            } else if (focus != null && focus.action() == Action.HANDLED) {
                focus = null;
                dirty = true;
            } else return Action.LEAVE;
        } else if (held == null) {
            if ((key == SDLK_RETURN || key == SDLK_KP_ENTER) && focus != null) {
                var selected = focus;
                var result = activate(selected);
                if (result == Action.SHOW || result == Action.HANDLED) {
                    focusBody(selected.tool());
                }
                return result;
            }
            if (key == SDLK_TAB || key == SDLK_UP || key == SDLK_DOWN) {
                var candidates = controls.stream().filter(this::eligible).toList();
                int direction = key == SDLK_UP || key == SDLK_TAB && shift ? -1 : 1;
                int index = focus == null && direction < 0 ? 0 : candidates.indexOf(focus);
                focus = candidates.get(Math.floorMod(index + direction, candidates.size()));
                dirty = true;
            }
        }
        return Action.HANDLED;
    }

    /** Perform a command on this view or delegate it to the native window.
     * @param c selected control
     * @return command for the window owner
     */
    private Action activate(Control c) {
        var tool = c.tool();
        Action action = c.action();
        if (action == Action.OPTIONS || action == Action.VIEW || action == Action.COMMANDS) {
            if (visit != null && visit.actions() != null) visit.actions().interrupt();
            popup = popup == action ? null : action;
        } else {
            popup = null;
            if (COMMAND_ORDER.contains(action)) {
                if (meadow != null) meadow.perform(action);
                else visit.actions().perform(action);
            }
            else switch (action) {
                case CENTRE -> {
                    if (camera() != null) camera().centrePlayer();
                }
                case HIDE -> tools.hide(tool);
                case SHOW -> {
                    if (active(tool)) tools.hide(tool);
                    else tools.show(tool);
                }
                case NEXT -> {
                    var tabs = group(tool).tabs();
                    tools.select(tabs.get((tabs.indexOf(tool) + 1) % tabs.size()));
                }
                case FOLD -> tools.collapse(tool);
                case OPACITY -> tools.opacity(tool, switch (group(tool).opacity()) {
                    case 100 -> 75;
                    case 75 -> 50;
                    case 50 -> 30;
                    default -> 100;
                });
                case RESET -> tools.reset();
                case MOVE, HANDLED -> {
                    if (tool != null && !group(tool).collapsed()) tools.select(tool);
                }
                default -> { }
            }
        }
        rebuild();
        return action;
    }

    /** @param tool requested tool
     * @return whether the tool is visible */
    public boolean active(Tool tool) { return tools.active(tool); }

    @Override public void layout(CameraRig camera) {
        var b = tools.world();
        camera.layout(width, height + BAR, new Box(b.x(), b.y() + BAR, b.width(), b.height()));
    }

    @Override public void redraw() { dirty = true; }
}
