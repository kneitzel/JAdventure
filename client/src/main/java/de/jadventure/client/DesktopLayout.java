package de.jadventure.client;

import de.jadventure.client.DesktopPreferences.Dock;
import de.jadventure.client.DesktopPreferences.Panel;
import de.jadventure.client.DesktopPreferences.Tool;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Resolve one framebuffer layout for drawing tools, receiving input and sizing the scene viewport.
 *
 * <p>Construct a layout from framebuffer dimensions, panel preferences and focus. Reuse
 * the resulting boxes for drawing and hit testing in the same frame so an occluding
 * tool captures the same region that it paints. Grouped tools share the active tab's
 * geometry. Update the layout after a dimension, dock or focus change.
 * Persistent placement and profile ownership belong to {@link DesktopPreferences}.</p>
 */
final class DesktopLayout {
    /** Physical framebuffer width. */
    final int width;
    /** Physical framebuffer height. */
    final int height;
    /** Logical design pixels to framebuffer pixels. */
    final float scale;
    /** Letterboxed origin for the account forms. */
    final float originX;
    /** Letterboxed origin for the account forms. */
    final float originY;
    /** Visible tool bounds in back-to-front order. */
    final Map<Tool, Box> tools;
    /** Height of the native horizontal toolbar. */
    final int toolbar;
    /** Height of a collapsed tool in physical pixels. */
    final float headerHeight;
    /** Camera viewport after removing docked space. */
    final CameraRig.Viewport world;
    /** Visible tabs for each active group representative. */
    private final Map<Tool, List<Tool>> groups;
    /** Panel hit order with the highest layer first. */
    private final List<Tool> hitOrder;

    /**
     * Lay out legacy docks with default presentation settings.
     * @param width framebuffer width
     * @param height framebuffer height
     * @param dock profile's current location for each panel
     */
    DesktopLayout(int width, int height, Function<Tool, Dock> dock) {
        this(width, height, tool -> Panel.defaults(dock.apply(tool)), null);
    }

    /**
     * Lay out panels with the focused tool as the active tab in its own dock.
     * @param width framebuffer width
     * @param height framebuffer height
     * @param panel profile's current arrangement for each panel
     * @param focused focused tool, or null
     */
    DesktopLayout(int width, int height, Function<Tool, Panel> panel, Tool focused) {
        this(width, height, panel, focused,
                dock -> focused != null && panel.apply(focused).dock() == dock ? focused : null);
    }

    /**
     * Fit docks around the camera, then overlay the floating tools independently of the camera.
     * @param width framebuffer width
     * @param height framebuffer height
     * @param panel profile's current arrangement for each panel
     * @param focused focused tool raised over other floating tools, or null
     * @param groupedSelection preferred active tab per dock, or null for a dock's default tab
     */
    DesktopLayout(int width, int height, Function<Tool, Panel> panel, Tool focused, Function<Dock, Tool> groupedSelection) {
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        scale = Math.min(this.width / 960f, this.height / 600f);
        originX = (this.width - 960 * scale) / 2;
        originY = (this.height - 600 * scale) / 2;
        toolbar = Math.max(1, Math.round(54 * scale));
        headerHeight = 33 * scale;
        var grouped = new EnumMap<Tool, List<Tool>>(Tool.class);
        var leftTools = placed(panel, Dock.LEFT, groupedSelection.apply(Dock.LEFT), grouped);
        var rightTools = placed(panel, Dock.RIGHT, groupedSelection.apply(Dock.RIGHT), grouped);
        var bottomTools = placed(panel, Dock.BOTTOM, groupedSelection.apply(Dock.BOTTOM), grouped);
        Function<Tool, Panel> dockPanel = tool -> dockGeometry(panel, tool, grouped.get(tool));
        int left = dockSize(leftTools, dockPanel, 234);
        int right = dockSize(rightTools, dockPanel, 234);
        int bottomHeight = bottomTools.equals(List.of(Tool.CHAT)) && !grouped.containsKey(Tool.CHAT) ? 148 : 182;
        int lower = bottomTools.isEmpty() ? 0 : bottomTools.stream().allMatch(tool -> dockPanel.apply(tool).collapsed())
                ? Math.round(headerHeight) : dockSize(bottomTools, dockPanel, bottomHeight);
        int worldHeight = Math.max(1, this.height - toolbar - lower);
        world = new CameraRig.Viewport(left, toolbar, Math.max(1, this.width - left - right), worldHeight);
        var panels = new LinkedHashMap<Tool, Box>();
        addSide(panels, leftTools, dockPanel, 0, left, worldHeight);
        addSide(panels, rightTools, dockPanel, this.width - right, right, worldHeight);
        addBottom(panels, bottomTools, dockPanel, lower, toolbar + worldHeight);
        for (Tool tool : Tool.values()) {
            if (tool != focused && panel.apply(tool).dock() == Dock.FLOATING) {
                panels.put(tool, floatingBox(panel.apply(tool)));
            }
        }
        if (focused != null && panel.apply(focused).dock() == Dock.FLOATING) {
            panels.put(focused, floatingBox(panel.apply(focused)));
        }
        tools = Collections.unmodifiableMap(panels);
        hitOrder = List.copyOf(panels.sequencedKeySet().reversed());
        groups = Map.copyOf(grouped);
    }

    /**
     * Convert logical account form coordinates into physical input coordinates.
     * @param x design column
     * @param y design row
     * @param width design width
     * @param height design height
     * @return physical framebuffer rectangle
     */
    Box form(float x, float y, float width, float height) {
        return new Box(originX + x * scale, originY + y * scale, width * scale, height * scale);
    }

    /**
     * Find the foremost panel at the pointer even if its background is translucent.
     * @param x physical pixel relative to left
     * @param y physical pixel relative to top
     * @return foremost tool, or null when none covers this point
     */
    Tool toolAt(float x, float y) {
        for (Tool tool : hitOrder) {
            if (tools.get(tool).contains(x, y)) {
                return tool;
            }
        }
        return null;
    }

    /**
     * Check the unobstructed world viewport using the same rectangle passed to the camera.
     * @param x physical pixel relative to left
     * @param y physical pixel relative to top
     * @return whether the camera and world selection may receive this input
     */
    boolean hitsWorld(float x, float y) {
        return new Box(world.x(), world.y(), world.width(), world.height()).contains(x, y) && toolAt(x, y) == null;
    }

    /**
     * Return the reachable tabs shown inside an active group's rectangle.
     * @param tool active grouped tool or standalone tool
     * @return all visible tabs, or an empty list for standalone tools
     */
    List<Tool> group(Tool tool) {
        return groups.getOrDefault(tool, List.of());
    }

    /**
     * Translate a dragged title position into a stable fraction of the window's available space.
     * @param panel tool whose placement is being dragged
     * @param left target left position in physical pixels
     * @param top target top position in physical pixels
     * @return revised floating arrangement with an accessible title
     */
    Panel floatingPosition(Panel panel, float left, float top) {
        int x = normalize(left, width - dimension(panel, 300));
        int y = normalize(top - toolbar, height - toolbar - dimension(panel, 245));
        return panel.withDock(Dock.FLOATING).withPosition(x, y);
    }

    /**
     * Size the dock according to the largest displayed tool on that edge.
     * @param edge tools visible in the dock
     * @param panel preferences for each tool
     * @param nominal logical width or height for an unscaled dock
     * @return reserved width or height in pixels
     */
    private int dockSize(List<Tool> edge, Function<Tool, Panel> panel, int nominal) {
        return Math.round(edge.stream().map(tool -> dimension(panel.apply(tool), nominal)).max(Float::compare).orElse(0f));
    }

    /**
     * Lay out vertical docks giving collapsed panels their title and sharing the remainder by scale.
     * @param panels destination rectangle mapping
     * @param tools panels visible on this edge
     * @param panel preferences for each tool
     * @param x dock left edge
     * @param width dock width
     * @param height available height beneath the tool strip
     */
    private void addSide(Map<Tool, Box> panels, List<Tool> tools, Function<Tool, Panel> panel, int x, int width, int height) {
        int opened = 0;
        int collapsed = 0;
        for (Tool tool : tools) {
            if (panel.apply(tool).collapsed()) {
                collapsed++;
            } else {
                opened += panel.apply(tool).size();
            }
        }
        float openHeight = Math.max(0, height - collapsed * headerHeight);
        float y = toolbar;
        for (Tool tool : tools) {
            Panel settings = panel.apply(tool);
            float span = settings.collapsed() ? headerHeight : openHeight * settings.size() / opened;
            panels.put(tool, new Box(x, y, width, span));
            y += span;
        }
    }

    /**
     * Share the bottom dock width by scale, painting collapsed titles at their reduced height.
     * @param panels destination rectangle mapping
     * @param tools panels visible on this edge
     * @param panel preferences for each tool
     * @param height reserved height
     * @param y dock top edge
     */
    private void addBottom(Map<Tool, Box> panels, List<Tool> tools, Function<Tool, Panel> panel, int height, int y) {
        int size = tools.stream().mapToInt(tool -> panel.apply(tool).size()).sum();
        float x = 0;
        for (Tool tool : tools) {
            Panel settings = panel.apply(tool);
            float span = (float) width * settings.size() / size;
            panels.put(tool, new Box(x, y, span, settings.collapsed() ? Math.min(headerHeight, height) : height));
            x += span;
        }
    }

    /**
     * Collect each independently placed pane and the selected representative of the tab group for an edge.
     * @param panel settings for each tool
     * @param side dock being arranged
     * @param preferred preferred active tab, or null if none has been chosen
     * @param groups destination for visible tab groups
     * @return representatives in stable tool order
     */
    private static List<Tool> placed(Function<Tool, Panel> panel, Dock side, Tool preferred, Map<Tool, List<Tool>> groups) {
        var tools = new ArrayList<Tool>();
        var tabs = new ArrayList<Tool>();
        for (Tool tool : Tool.values()) {
            Panel settings = panel.apply(tool);
            if (settings.dock() == side) {
                if (settings.grouped()) {
                    if (tabs.isEmpty()) {
                        tools.add(tool);
                    }
                    tabs.add(tool);
                } else {
                    tools.add(tool);
                }
            }
        }
        if (!tabs.isEmpty()) {
            Tool active = tabs.contains(preferred) ? preferred : tabs.getFirst();
            tools.set(tools.indexOf(tabs.getFirst()), active);
            if (tabs.size() > 1) {
                groups.put(active, List.copyOf(tabs));
            }
        }
        return tools;
    }

    /**
     * Reserve a shared tab rectangle independently of which tab is presently shown.
     * @param panel settings for each tool
     * @param active active tab or standalone tool
     * @param tabs group members, or null for a standalone tool
     * @return geometry used to reserve space in the dock
     */
    private static Panel dockGeometry(Function<Tool, Panel> panel, Tool active, List<Tool> tabs) {
        Panel settings = panel.apply(active);
        if (tabs == null) {
            return settings;
        }
        int size = tabs.stream().mapToInt(tool -> panel.apply(tool).size()).max().orElse(settings.size());
        boolean collapsed = tabs.stream().allMatch(tool -> panel.apply(tool).collapsed());
        return settings.withSize(size).withCollapsed(collapsed);
    }

    /**
     * Fit a floating tool entirely inside the window below the toolbar.
     * @param panel tool preference
     * @return tool input and drawing rectangle
     */
    private Box floatingBox(Panel panel) {
        float width = dimension(panel, 300);
        float expandedHeight = dimension(panel, 245);
        float left = Math.max(0, this.width - width) * panel.x() / Panel.POSITION_LIMIT;
        float top = toolbar + Math.max(0, height - toolbar - expandedHeight) * panel.y() / Panel.POSITION_LIMIT;
        return new Box(left, top, width, panel.collapsed() ? headerHeight : expandedHeight);
    }

    /**
     * Convert a preferred framebuffer offset to thousandths of the remaining space.
     * @param position target offset inside the floating area
     * @param extent maximum offset for a fully visible expanded panel
     * @return normalized coordinate
     */
    private static int normalize(float position, float extent) {
        return extent <= 0 ? 0 : Math.clamp(Math.round(position * Panel.POSITION_LIMIT / extent), 0, Panel.POSITION_LIMIT);
    }

    /**
     * Apply the current framebuffer ratio and tool-specific scale.
     * @param panel tool preference
     * @param nominal logical dimension at standard size
     * @return scaled physical dimension
     */
    private float dimension(Panel panel, int nominal) {
        return nominal * scale * panel.size() / 100;
    }

    /**
     * Half-open rectangle in physical pixels with the top-left origin used by SDL.
     * @param x column from left
     * @param y row from top
     * @param width horizontal extent
     * @param height vertical extent
     */
    record Box(float x, float y, float width, float height) {
        /**
         * Match one native pointer event to this physical rectangle.
         * @param px pointer column
         * @param py pointer row
         * @return whether the pointer is inside the rectangle
         */
        boolean contains(float px, float py) {
            return px >= x && py >= y && px < x + width && py < y + height;
        }
    }
}
