package org.jadv.client.inventory;

import com.google.protobuf.Struct;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.font.FontRenderContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.model.ItemType;
import org.jadv.protocol.terrain.Point;

import static org.jadv.client.workspace.tools.ToolPaint.*;

/** Clickable offers from a single release. Never include private quantities on the ground. */
@NoArgsConstructor(access = AccessLevel.PUBLIC)
public final class GroundItems {
    /** Enough recent identities for two full releases and a private store. */
    private static final int CAPACITY = 2048;
    /** Keep a short number for a piece across changes of place. */
    private final LinkedHashMap<String, Long> numbers = new LinkedHashMap<>(128, .75f, true);
    /** Never reassign a number to another piece in this release. */
    private long serial;
    /** Measure label widths before painting in the same logical font as the workspace. */
    private static final Font FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);
    /** Design units, independent of the current desktop pixel ratio. */
    private static final FontRenderContext METRICS = new FontRenderContext(null, true, true);
    /** Absolute playable bounds including the menu offset. */
    private Box world;
    /** Visible drops in paint order. */
    private List<Drop> drops = List.of();

    /** Offers sharing one label because the available vertical space was exhausted. */
    private final Map<Box, List<Drop>> stacks = new LinkedHashMap<>();
    /** Selected instance at each crowded label. */
    private final Map<Box, Integer> cursors = new LinkedHashMap<>();
    /** Comparison delivered only for the current personal ground selection. */
    private Struct comparison;
    /** Non-actionable overlay bounds used only for scrolling overflowing comparison lines. */
    private Box detailBox;
    private int detailFirst;
    private int detailLimit;

    /** A label and the projected footprint it identifies.
     * @param id permanent instance ID
     * @param caption display name and local number
     * @param grade confirmed grade, absent in a legacy view
     * @param plate clickable caption
     * @param model clickable bounds of the loose model
     */
    private record Drop(String id, String caption, ItemGrade grade, Box plate, Box model) {}

    /** Preserve a visible identity without retaining every past offer.
     * @param id confirmed instance ID
     * @return order in which this release first displayed the piece
     */
    public long ordinal(String id) {
        long result = numbers.computeIfAbsent(id, ignored -> ++serial);
        if (numbers.size() > CAPACITY) numbers.pollFirstEntry();
        return result;
    }

    /** Format one identity for labels and private tools.
     * @param id confirmed instance ID
     * @return short display label
     */
    public String number(String id) {
        return "#" + ordinal(id);
    }

    /** Replace all old hit areas, including on an otherwise unchanged inventory.
     * @param frame authorised items
     * @param camera current projection
     * @return whether the overlay needs repainting
     */
    public boolean update(Frame frame, CameraRig camera) {
        var next = new ArrayList<Drop>();
        for (String id : frame.ground().keySet().stream().sorted().toList()) {
            // Appearance aliases retain their model but confer no pickup permission.
            if (!ItemOrder.canonical(id)) continue;
            String typeId=frame.types().get(id);
            var type=org.jadv.protocol.model.QuestFlower.TYPE.equals(typeId)
                    ? org.jadv.protocol.model.QuestFlower.DISPLAY : Game.ACCOUNT_TYPES.get(typeId);
            if (type == null) continue;
            var drop = project(camera, frame.ground().get(id), id, type, frame.groundGrades().get(id), next);
            if (drop != null) next.add(drop);
        }
        boolean changed = !camera.box().equals(world) || !drops.equals(next);
        if (changed) {
            var previous = new LinkedHashMap<>(stacks);
            stacks.clear();
            for (var drop : next) stacks.computeIfAbsent(drop.plate(), ignored -> new ArrayList<>()).add(drop);
            cursors.keySet().removeIf(key -> !previous.get(key).equals(stacks.get(key)));
            world = camera.box();
            drops = next;
        }
        return changed;
    }

    /** Fit the upright caption above or below the model. The long blades lie north to south.
     * @param camera current view
     * @param point authoritative ground location
     * @param id permanent instance ID
     * @param type released catalogue definition
     * @param grade confirmed base grade, possibly absent
     * @param placed visible pieces already assigned a label
     * @return projected piece, or null outside the viewport
     */
    private Drop project(CameraRig camera, Point point, String id, ItemType type, ItemGrade grade, List<Drop> placed) {
        String caption = number(id) + "  " + (grade == null ? "" : grade.display() + " · ") + type.name();
        Box area = camera.box();
        var gear = Gear.Type.resolve(type.id());
        double height = gear == null ? .18 : gear.getHeight();
        double length = switch (gear) {
            case null -> .16;
            case GREATSWORD -> .8;
            case SWORD -> .51;
            default -> .43;
        };
        var centre = camera.screen(point.x(), point.y(), height);
        var edge = camera.screen(point.x() + .32, point.y() + length, height * 2);
        int x = (int) Math.round(centre.x());
        int y = (int) Math.round(centre.y());
        int rx = Math.max(9, (int) Math.ceil(edge.x() - centre.x()));
        int ry = Math.max(9, (int) Math.ceil(centre.y() - edge.y()));
        if (x + rx < area.x() || x - rx >= area.x() + area.width()
                || y + ry < area.y() || y - ry >= area.y() + area.height()) return null;
        int width = Math.min(area.width(), (int) Math.ceil(FONT.getStringBounds(caption, METRICS).getWidth()) + 20);
        int left = Math.clamp(x - width / 2, area.x(), area.x() + area.width() - width);
        Box model = new Box(x - rx, y - ry, 2 * rx + 1, 2 * ry + 1);
        int above = y - ry - 24;
        int below = y + ry + 4;
        int start = area.y() + (area.height() >= 180 ? 42 : 0);
        int limit = area.y() + Tools.statusTop(area) - 20;
        above = Math.min(above, limit);
        below = Math.max(below, start);
        // Give stacked offers separate clickable labels while there is room on screen.
        while (above >= start || below <= limit) {
            if (above >= start && clear(placed, left, above, width)) {
                return new Drop(id, caption, grade, new Box(left, above, width, 20), model);
            }
            if (below <= limit && clear(placed, left, below, width)) {
                return new Drop(id, caption, grade, new Box(left, below, width, 20), model);
            }
            above -= 22;
            below += 22;
        }
        int row = Math.clamp(y - ry - 24, start, limit);
        if (clear(placed, left, row, width)) return new Drop(id, caption, grade, new Box(left, row, width, 20), model);
        // Share the nearest existing label. The wheel changes the exact instance hit below.
        var closest = placed.stream().map(Drop::plate).min(java.util.Comparator.comparingDouble(
                b -> Math.hypot(b.x() + b.width() * .5 - x, b.y() - y)));
        return new Drop(id, caption, grade, closest.orElseThrow(), model);
    }

    /** Test for a free horizontal strip beside previously captioned items.
     * @param placed existing labels
     * @param left proposed left edge
     * @param top proposed top edge
     * @param width caption width
     * @return whether no other caption will be obscured
     */
    private static boolean clear(List<Drop> placed, int left, int top, int width) {
        for (var drop : placed) {
            var b = drop.plate();
            if (left < b.x() + b.width() && b.x() < left + width && Math.abs(top - b.y()) < 22) return false;
        }
        return true;
    }

    /** Draw ground labels in absolute design coordinates.
     * @param g drawing context at the top left of the window
     */
    public void draw(Graphics2D g) {
        for (var entry : stacks.entrySet()) {
            var b = entry.getKey();
            var group = entry.getValue();
            var drop = group.get(cursors.getOrDefault(b, 0));
            var clip = g.getClip();
            g.clipRect(b.x(), b.y(), b.width(), b.height());
            g.setColor(DARK);
            g.fillRoundRect(b.x(), b.y(), b.width(), b.height(), 9, 9);
            String text = group.size() == 1 ? drop.caption() : "↕ " + drop.caption();
            label(g, text, b.x() + 6, b.y() + 14, 12, drop.grade() == null ? GOLD : new Color(drop.grade().rgb()));
            g.setClip(clip);
        }
        drawComparison(g);
    }

    /** Replace the optional hover response without modifying any pickup regions. */
    boolean comparison(Struct next) {
        if (java.util.Objects.equals(comparison,next)) return false;
        comparison=next;
        detailFirst=detailLimit=0;
        detailBox=null;
        return true;
    }

    private void drawComparison(Graphics2D g) {
        detailBox=null;
        if (world==null || comparison==null) return;
        var view=ItemComparisonView.read(comparison);
        var key=comparison.getFieldsOrDefault("item",com.google.protobuf.Value.getDefaultInstance()).getStringValue();
        var drop=drops.stream().filter(row->row.id().equals(key)).findFirst().orElse(null);
        if (view==null || drop==null) return;
        var lines=new ArrayList<ItemComparisonView.Text>();
        lines.add(view.summary());
        lines.addAll(view.details());
        int visible=Math.min(lines.size(),Math.max(1,(world.height()-20)/20));
        detailLimit=lines.size()-visible;
        detailFirst=Math.min(detailFirst,detailLimit);
        int width=Math.min(world.width(),lines.stream().mapToInt(line->(int)Math.ceil(FONT.getStringBounds(line.label(),METRICS).getWidth())+16)
                .max().orElse(130));
        int height=20*visible+6;
        int x=Math.clamp(drop.plate().x(),world.x(),world.x()+world.width()-width);
        int y=Math.clamp(drop.plate().y()+22,world.y(),Math.max(world.y(),world.y()+world.height()-height));
        detailBox=new Box(x,y,width,height);
        var clip=g.getClip();
        g.clipRect(x,y,width,height);
        g.setColor(DARK);
        g.fillRoundRect(x,y,width,height,9,9);
        for (int line=0;line<visible;line++) {
            var entry=lines.get(detailFirst+line);
            label(g,entry.label(),x+8,y+17+20*line,12,entry.ink()==null?LIGHT:entry.ink());
        }
        g.setClip(clip);
    }

    /** Cycle only a shared label under the pointer, without changing zoom.
     * @param x absolute design column
     * @param y absolute design row
     * @param direction signed wheel direction
     * @return true if the label consumed this event
     */
    public boolean rotate(int x, int y, int direction) {
        if (detailBox!=null && detailBox.contains(x,y) && detailLimit>0) {
            detailFirst=Math.clamp(detailFirst+Integer.signum(direction),0,detailLimit);
            return true;
        }
        for (var entry : stacks.entrySet()) {
            var box = entry.getKey();
            int size = entry.getValue().size();
            if (size > 1 && box.contains(x, y)) {
                cursors.put(box, Math.floorMod(cursors.getOrDefault(box, 0) + direction, size));
                return true;
            }
        }
        return false;
    }

    /** Prefer captions over bodies underneath, in reverse paint order.
     * @param x absolute design column
     * @param y absolute design row
     * @return released instance ID or null outside a piece
     */
    String hover(int x,int y) {
        if (detailBox!=null && detailBox.contains(x,y) && comparison!=null)
            return comparison.getFieldsOrDefault("item",com.google.protobuf.Value.getDefaultInstance()).getStringValue();
        return hit(x,y);
    }

    public String hit(int x, int y) {
        if (world == null || !world.contains(x, y)) return null;
        for (var entry : stacks.entrySet()) {
            var box = entry.getKey();
            if (box.contains(x, y)) return entry.getValue().get(cursors.getOrDefault(box, 0)).id();
        }
        for (var drop : drops.reversed()) if (drop.model().contains(x, y)) return drop.id();
        return null;
    }
}
