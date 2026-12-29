package org.jadv.client.workspace.tools;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.jadv.client.render.model.Clip;

/** One character's view. Desired placement survives temporary constraints of the window. */
public final class Tools {
    /** Stable storage names and the menu labels presented to players. */
    @lombok.RequiredArgsConstructor
    public enum Tool {
        /** Current character. */
        CHARACTER("Charakter"),
        /** Carried items. */
        INVENTORY("Inventar"),
        /** Worn items. */
        EQUIPMENT("Ausrüstung"),
        /** Nearby observations. */
        SURROUNDINGS("Umgebung"),
        /** Event and system messages. */
        EVENTS("Ereignisse"),
        /** Local map. */
        MAP("Karte"),
        /** Available abilities. */
        SKILLS("Fähigkeiten"),
        /** Quest journal. */
        JOURNAL("Journal"),
        /** Individual containers. */
        BAGS("Taschen"),
        /** Active effects. */
        EFFECTS("Effekte"),
        /** Character attributes. */
        STATS("Werte"),
        /** Action shortcuts. */
        SHORTCUTS("Kurzbefehle"),
        /** Independent view of the second worn bag. */
        BAG2("Tasche 2"),
        /** Independent view of the third worn bag. */
        BAG3("Tasche 3"),
        /** Independent view of the fourth worn bag. */
        BAG4("Tasche 4"),
        /** Current group members and invitations. */
        GROUP("Gruppe"),
        /** Live messages and outgoing text. */
        CHAT("Chat"),
        /** Player development and eligible class paths. */
        CAREER("Entwicklung"),
        /** Personal rewards and resurrection offers. */
        LOOT("Beute und Wiederkehr"),
        /** Personal merchant cart and buyback rights. */
        MARKET("Handel"),
        /** Direct trade with another visitor. */
        EXCHANGE("Spielertausch"),
        /** The village smith and personal occupation tasks. */
        WORKSHOP("Werkstatt"),
        /** Choices offered by the currently observed farmer. */
        STORY("Gespräch"),
        /** Personal faction standing and local remedies. */
        FACTIONS("Fraktionen"),
        /** Compact list of selected active objectives. */
        PINS("Angeheftet"),
        /** Optional graphics timings and current quality tiers. */
        GRAPHICS("Grafikdiagnose");

        /** German display text. */
        @lombok.Getter
        @lombok.experimental.Accessors(fluent = true)
        private final String label;
    }

    /** Available placements inside the game window. */
    public enum Dock {
        /** Floating over the world. */
        FREE,
        /** Left of the world. */
        LEFT,
        /** Right of the world. */
        RIGHT,
        /** Below the world. */
        BOTTOM
    }

    /** Bounds in logical units relative to the space below the menu.
     * @param x left
     * @param y top
     * @param width horizontal extent
     * @param height vertical extent
     */
    public record Box(int x, int y, int width, int height) {
        /** Test a pointer in the same coordinate system.
         * @param x pointer column
         * @param y pointer row
         * @return true including left and top but excluding right and bottom
         */
        public boolean contains(int x, int y) {
            return x >= this.x && y >= this.y && x < this.x + width && y < this.y + height;
        }
    }

    /** Immutable render and hit-test snapshot.
     * @param tabs visible tabs in order
     * @param active selected tab
     * @param dock current placement
     * @param box actual space including title and handles
     * @param opacity percentage from 30 through 100
     * @param collapsed true when only the title is visible
     */
    public record Group(List<Tool> tabs, Tool active, Dock dock, Box box, int opacity, boolean collapsed) {
        /** Clip interactive content to the same bounds used for painting.
         * @return the available body below the title, empty when folded
         */
        public Box body() {
            return new Box(box.x + 2, box.y + TITLE, box.width - 4, Math.max(0, box.height - TITLE - 2));
        }
    }

    /** Preferred state, including closed tabs. Never overwrite this with the fitted bounds. */
    static final class Panel {
        /** All assigned tabs in order. */
        final List<Tool> tabs = new ArrayList<>();
        /** Hidden tabs retain their place. */
        final EnumSet<Tool> hidden = EnumSet.noneOf(Tool.class);
        /** Selected tab or first one when all are hidden. */
        Tool active;
        /** Placement. */
        Dock dock = Dock.FREE;
        /** Requested origin and size. */
        Box preferred = new Box(40, 40, 280, 220);
        /** Requested opacity as a percentage. */
        int opacity = 100;
        /** User-selected title-only state. */
        boolean collapsed;

        /** Start with one visible tab.
         * @param tool initial member
         */
        Panel(Tool tool) {
            tabs.add(tool);
            active = tool;
        }

        /** Decide whether to allocate space to this group.
         * @return whether the panel has a visible tab
         */
        boolean visible() {
            return tabs.size() > hidden.size();
        }

        /** Recover selection when a tab closes or leaves. */
        void repair() {
            if (!tabs.contains(active) || hidden.contains(active)) {
                active = tabs.stream().filter(t -> !hidden.contains(t)).findFirst().orElse(tabs.getFirst());
            }
        }

        /** Build one immutable group.
         * @param box fitted bounds
         * @param folded current title-only state
         * @return visible tabs and current geometry
         */
        Group snapshot(Box box, boolean folded) {
            return new Group(tabs.stream().filter(t -> !hidden.contains(t)).toList(),
                    active, dock, box, opacity, folded);
        }
    }

    /** Minimum width of a normal tool. */
    public static final int MIN_WIDTH = 200;
    /** Minimum height of an expanded tool. */
    public static final int MIN_HEIGHT = 112;
    /** Highest accepted coordinate or dimension in a local file. */
    static final int LIMIT = 65535;
    /** Height of a folded panel. */
    public static final int TITLE = 32;
    /** Profile storage, independent of all server state. */
    private final ToolStore store;
    /** Personal account layouts have live group and chat docks. */
    private final boolean personal;
    /** Preferred order, back to front. */
    private final List<Panel> panels = new ArrayList<>();
    /** Available logical width. */
    private int width = 1100;
    /** Available logical height. */
    private int height = 600;
    /** Fitted groups, docked below floating overlays. */
    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private List<Group> groups;
    /** Unobstructed world viewport before floating overlays. */
    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private Box world;

    /** Restore one profile or choose the initial arrangement.
     * @param store profile storage
     * @param personal whether fresh layouts open the account group and chat docks
     */
    private Tools(ToolStore store, boolean personal) {
        this.personal = personal;
        this.store = store;
        panels.addAll(store.read());
        if (!personal) {
            hide(Tool.CAREER);
            hide(Tool.CHAT);
            hide(Tool.GROUP);
            hide(Tool.LOOT);
            hide(Tool.MARKET);
            hide(Tool.EXCHANGE);
            hide(Tool.WORKSHOP);
            hide(Tool.STORY);
            hide(Tool.FACTIONS);
            hide(Tool.PINS);
        }
        if (panels.isEmpty()) reset();
        else fit();
    }

    /** Open a local meadow profile.
     * @param name Robin or Mira
     * @return isolated view
     * @throws IllegalArgumentException for another name
     */
    public static Tools local(String name) {
        if (!"Robin".equals(name) && !"Mira".equals(name)) throw new IllegalArgumentException("Unbekannte Figur");
        return new Tools(new ToolStore(name), false);
    }

    /** Open one view of a selected character.
     * @param id character identifier
     * @param wizard select the separate wizard view
     * @return isolated view
     */
    public static Tools character(UUID id, boolean wizard) {
        return new Tools(new ToolStore((wizard ? "wizard-" : "game-") + id), !wizard);
    }

    /** Check whether this profile has access to a menu entry.
     * @param tool requested tool
     * @return whether the layout can expose this tool
     */
    public boolean supports(Tool tool) {
        return personal || switch (tool) {
            case CHAT, GROUP, CAREER, LOOT, MARKET, EXCHANGE, WORKSHOP, STORY, FACTIONS, PINS -> false;
            default -> true;
        };
    }

    /** Save preferred sizes and tab assignments for this identity.
     * @return whether the whole arrangement was stored
     */
    public boolean save() {
        return store.write(panels);
    }

    /** Restore the default docks and discard old tool preferences for this view. */
    public void reset() {
        panels.clear();
        var inventory = new Panel(Tool.INVENTORY);
        inventory.tabs.add(Tool.EQUIPMENT);
        inventory.dock = Dock.RIGHT;
        if (personal) {
            var group = new Panel(Tool.GROUP);
            group.dock = Dock.LEFT;
            panels.add(group);
            var chat = new Panel(Tool.CHAT);
            chat.dock = Dock.BOTTOM;
            chat.preferred = new Box(0, 0, 400, 144);
            panels.add(chat);
        }
        panels.add(inventory);
        fit();
    }

    /** Reflow without modifying the saved preferences.
     * @param width available logical width
     * @param height available logical height
     */
    public void layout(int width, int height) {
        if (width <= 0 || height <= 0 || (this.width == width && this.height == height)) return;
        this.width = width;
        this.height = height;
        fit();
    }

    /** Locate a tab including hidden members.
     * @param tool tab to find
     * @return containing panel or null
     */
    private Panel find(Tool tool) {
        for (Panel panel : panels) if (panel.tabs.contains(tool)) return panel;
        return null;
    }

    /** Reveal and raise a tab, creating a floating group on first use.
     * @param tool requested tool
     */
    public void show(Tool tool) {
        if (!supports(tool)) return;
        Panel panel = find(tool);
        if (panel == null) {
            panel = new Panel(tool);
            int offset = 24 * (panels.size() % 6);
            panel.preferred = tool == Tool.GRAPHICS ? new Box(40 + offset, 40 + offset, 320, 260)
                    : new Box(40 + offset, 40 + offset, panel.preferred.width, panel.preferred.height);
        }
        panel.hidden.remove(tool);
        activate(panel, tool);
    }

    /** Hide without forgetting a tab's place.
     * @param tool tool to hide
     */
    public void hide(Tool tool) {
        Panel panel = find(tool);
        if (panel == null) return;
        panel.hidden.add(tool);
        panel.repair();
        fit();
    }

    /** Raise a visible member and expand its panel.
     * @param tool selected tab
     */
    public void select(Tool tool) {
        Panel panel = find(tool);
        if (panel != null && !panel.hidden.contains(tool)) activate(panel, tool);
    }

    /** Put the panel at the front of its layer.
     * @param panel containing panel
     * @param tool visible member
     */
    private void activate(Panel panel, Tool tool) {
        panel.active = tool;
        panel.collapsed = false;
        panels.remove(panel);
        panels.add(panel);
        fit();
    }

    /** Detach only one tab, retaining its size and opacity.
     * @param tool tab to detach
     * @return new single-tab group
     */
    private Panel detach(Tool tool) {
        var single = new Panel(tool);
        Panel previous = find(tool);
        if (previous != null) {
            single.preferred = previous.preferred;
            single.opacity = previous.opacity;
            previous.hidden.remove(tool);
            previous.tabs.remove(tool);
            if (previous.tabs.isEmpty()) panels.remove(previous);
            else previous.repair();
        }
        return single;
    }

    /** Move one tab to an edge or undock it.
     * @param tool moving tab
     * @param dock requested placement
     */
    public void dock(Tool tool, Dock dock) {
        Panel single = detach(tool);
        single.dock = dock;
        if (dock != Dock.FREE) {
            for (Panel panel : panels) {
                if (panel.dock == dock) {
                    panel.tabs.add(tool);
                    activate(panel, tool);
                    return;
                }
            }
        }
        activate(single, tool);
    }

    /** Join an existing tab group.
     * @param moving tab to add
     * @param target tab in the destination
     */
    public void join(Tool moving, Tool target) {
        Panel panel = find(target);
        if (panel == null || moving == target) return;
        detach(moving);
        panel.tabs.add(moving);
        activate(panel, moving);
    }

    /** Move one tab to an absolute free position.
     * @param tool moving tab
     * @param x desired left
     * @param y desired top
     */
    public void move(Tool tool, int x, int y) {
        Panel panel = detach(tool);
        Box b = panel.preferred;
        panel.preferred = new Box(Math.clamp(x, 0, LIMIT), Math.clamp(y, 0, LIMIT), b.width, b.height);
        activate(panel, tool);
    }

    /** Set the group's preferred size before fitting.
     * @param tool member
     * @param width desired width
     * @param height desired height
     */
    public void resize(Tool tool, int width, int height) {
        Panel panel = find(tool);
        if (panel == null) return;
        Box b = panel.preferred;
        panel.preferred = new Box(b.x, b.y, Math.clamp(width, MIN_WIDTH, LIMIT),
                Math.clamp(height, MIN_HEIGHT, LIMIT));
        fit();
    }

    /** Keep even translucent controls visible and interactive.
     * @param tool member
     * @param percent requested opacity
     */
    public void opacity(Tool tool, int percent) {
        Panel panel = find(tool);
        if (panel == null) return;
        panel.opacity = Math.clamp(percent, 30, 100);
        fit();
    }

    /** Toggle title-only presentation.
     * @param tool member
     */
    public void collapse(Tool tool) {
        Panel panel = find(tool);
        if (panel == null || panel.hidden.contains(tool)) return;
        boolean folded = groups.stream().anyMatch(g -> g.tabs.contains(tool) && g.collapsed);
        if (folded) activate(panel, tool);
        else {
            panel.collapsed = true;
            fit();
        }
    }

    /** Lay out the bottom and sides first, overlay floating groups last. */
    private void fit() {
        var result = new ArrayList<Group>();
        var sides = panels.stream().filter(p -> p.visible() && (p.dock == Dock.LEFT || p.dock == Dock.RIGHT)).toList();
        var open = sides.stream().filter(p -> !p.collapsed).toList();
        int count = Math.min(open.size(), Math.max(0, width - MIN_WIDTH) / MIN_WIDTH);
        var expanded = open.subList(open.size() - count, open.size());
        int top = count < sides.size() ? Math.min(TITLE, height - 1) : 0;
        int bottom = height;
        for (Panel panel : panels) {
            if (panel.dock != Dock.BOTTOM || !panel.visible()) continue;
            boolean folded = panel.collapsed || height - top < MIN_HEIGHT * 2;
            int h = Math.min(folded ? TITLE : panel.preferred.height, Math.max(0, height - top - MIN_HEIGHT));
            bottom -= h;
            result.add(panel.snapshot(new Box(0, bottom, width, h), folded));
        }
        int left = 0;
        int right = width;
        for (Panel panel : sides) {
            boolean folded = !expanded.contains(panel);
            int limit = folded ? width / (sides.size() - count) : (width - MIN_WIDTH) / count;
            int w = Math.min(panel.preferred.width, limit);
            boolean west = panel.dock == Dock.LEFT;
            Box box = new Box(west ? 0 : width - w, folded ? 0 : top, w, folded ? top : bottom - top);
            result.add(panel.snapshot(box, folded));
            if (!folded) {
                if (west) left = w;
                else right -= w;
            }
        }
        world = new Box(left, top, right - left, bottom - top);
        for (Panel panel : panels) {
            if (!panel.visible() || panel.dock != Dock.FREE) continue;
            Box b = panel.preferred;
            int w = Math.min(width, b.width);
            int h = Math.min(height, panel.collapsed ? TITLE : b.height);
            result.add(panel.snapshot(new Box(Math.min(b.x, width - w), Math.min(b.y, height - h),
                    w, h), panel.collapsed));
        }
        groups = List.copyOf(result);
    }

    /** Reserve a strip for accessible offers even at minimum viewport height.
     * @param world playable area
     * @return first permitted status row relative to the viewport
     */
    public static int statusTop(Tools.Box world) {
        return Math.max(world.height() >= 180 ? 64 : 22, world.height() - 139);
    }

    /** A pointer event has exactly one owner. */
    public enum Action {
        /** Event consumed by this view. */
        HANDLED,
        /** Offer this click to the game. */
        WORLD,
        /** Leave this view. */
        LEAVE,
        /** Follow the admitted player again. */
        CENTRE,
        /** Open movement controls in a compact workspace. */
        COMMANDS,
        /** Adopt walking pace. */
        WALK,
        /** Adopt running pace. */
        RUN,
        /** Request a sprint. */
        SPRINT,
        /** Direct one strike at the current enemy. */
        STRIKE,
        /** Begin a blocking gesture. */
        BLOCK,
        /** Release movement and combat. */
        HALT,
        /** Toggle protection for friendly NPCs. */
        PROTECT,
        /** Ask to cross at the account world portal. */
        JOURNEY,
        /** Return from a private run using the confirmed personal origin. */
        RETURN,
        /** Change native display mode. */
        FULLSCREEN,
        /** Open the separate authorised wizard inspection. */
        WIZARD,
        /** Increase the UI scale. */
        LARGER,
        /** Decrease the UI scale. */
        SMALLER,
        /** Cycle the geometry profile in the options menu. */
        MODEL_QUALITY,
        /** Choose a manual pose cadence independently of mesh detail. */
        ANIMATION_QUALITY,
        /** Toggle adaptive graphics without altering saved profile ceilings. */
        GRAPHICS_AUTO,
        /** Show tool choices. */
        VIEW,
        /** Show display choices. */
        OPTIONS,
        /** Open a tool or hide the active tab from the view menu. */
        SHOW,
        /** Restore the factory arrangement. */
        RESET,
        /** Open preferences for old layouts. */
        LEGACY,
        /** Move an active tab. */
        MOVE,
        /** Resize its group. */
        SIZE,
        /** Cycle tabs. */
        NEXT,
        /** Change opacity. */
        OPACITY,
        /** Reduce to the title strip or expand. */
        FOLD,
        /** Hide one tab. */
        HIDE,
        /** Dismiss a menu without propagating the event. */
        DISMISS
    }

    /** Check whether selecting the tool again should close it.
     * @param tool menu entry
     * @return true for the active tab of an expanded group
     */
    public boolean active(Tool tool) {
        return groups().stream().anyMatch(g -> g.active() == tool && !g.collapsed());
    }

    /** Logical height of the desktop menu. */
    public static final int BAR = 42;
}
