package org.jadv.client;

import org.jadv.client.Desk.Control;
import org.jadv.client.Tools.Box;
import org.jadv.client.Tools.Group;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;

import static org.jadv.client.Desk.Action.*;
import static org.jadv.client.Desk.BAR;
import static org.jadv.client.Tools.TITLE;

/** Paint tools and noninteractive indicators in the same order used for pointer routing. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class DeskView {
    /** Deep green chrome. */
    static final Color DARK = new Color(0x08262c);
    /** Active accent. */
    static final Color GOLD = new Color(0xffcd79);
    /** Quiet indicator text. */
    static final Color LIGHT = new Color(0xb9d3ca);
    /** Visible labels. */
    static final Color CREAM = new Color(0xfff6df);
    /** Current placement and controls. */
    private final Desk desk;

    /** Paint back to front in hit order.
     * @param g drawing context
     */
    void draw(Graphics2D g) {
        g.translate(0, BAR);
        indicators(g, desk.tools.world());
        g.setColor(DARK);
        g.fillRect(0, -BAR, desk.width, BAR);
        g.setColor(GOLD);
        g.fillRect(0, -2, desk.width, 2);
        var headingClip = g.getClip();
        g.clipRect(242, -BAR, Math.max(0, desk.width - (desk.visit == null && desk.meadow == null ? 340 : 492)), BAR);
        String heading = desk.visit == null && desk.width >= 820 ? "D R A C H E N W I E S E    /    " + desk.name : desk.name;
        label(g, heading, 242, -16, 13, GOLD);
        g.setClip(headingClip);
        for (Control c : desk.controls) {
            var b = c.box();
            if (c.action() == HANDLED) {
                group(g, desk.group(c.tool()));
                if (desk.focus == c) {
                    g.setColor(GOLD);
                    g.drawRect(b.x() + 1, b.y() + 1, b.width() - 3, b.height() - 3);
                }
                continue;
            }
            boolean menu = c.tool() == null || c.action() == SHOW;
            boolean bright = desk.focus == c || desk.popup == c.action();
            if (menu || bright) {
                g.setColor(bright ? GOLD : DARK);
                g.fillRect(b.x(), b.y(), b.width(), b.height() - (b.y() < 0 ? 2 : 0));
            }
            var clip = g.getClip();
            g.clipRect(b.x(), b.y(), b.width(), b.height());
            int inset = menu ? (b.width() <= 90 ? 9 : 14) : c.action() == MOVE ? 8 : 5;
            label(g, c.label(), b.x() + inset, b.y() + b.height() / 2 + 5,
                    c.action() == MOVE ? 13 : 14, bright ? DARK : c.action() == MOVE ? GOLD : CREAM);
            g.setClip(clip);
        }
        if (desk.visit != null) desk.visit.drawPopup(g);
        if (desk.preview != null) {
            Box b = desk.preview;
            g.setColor(new Color(8, 39, 43, 110));
            g.fillRect(b.x(), b.y(), b.width(), b.height());
            g.setColor(GOLD);
            g.setStroke(new BasicStroke(2));
            g.drawRect(b.x(), b.y(), b.width(), b.height());
            int x = Math.clamp(desk.pointerX - 72, 0, desk.width - 155);
            int y = Math.clamp(desk.pointerY - 38, 0, desk.height - 30);
            g.fillRoundRect(x, y, 155, 30, 8, 8);
            label(g, desk.held.label() + "  " + b.width() + " × " + b.height(), x + 7, y + 20, 12, DARK);
        }
    }

    /** Noninteractive displays cannot capture pointer input.
     * @param g drawing context
     * @param world remaining viewport
     */
    private void indicators(Graphics2D g, Box world) {
        var clip = g.getClip();
        g.clipRect(world.x(), world.y(), world.width(), world.height());
        if (desk.visit != null || desk.meadow != null) {
            if (desk.meadow != null) desk.meadow.indicators(g, world);
            else desk.visit.indicators(g, world);
            g.setClip(clip);
            return;
        }
        int x = world.x() + 10;
        int y = world.y() + (world.height() < 128 ? 2 : 10);
        int w = world.width() - 20;
        int bottom = world.y() + world.height() - (world.height() < 128 ? 36 : 44);
        badge(g, x, y, w / 2 - 3, "Werte   —");
        badge(g, x + w / 2 + 3, y, w / 2 - 3, "Ziel   —");
        if (world.height() < 128) {
            badge(g, x, y + 36, w, "Gruppe   —    ·    Vorschau");
        } else {
            badge(g, x, y + 40, world.height() < 170 ? w : 108, world.height() < 170 ? "Gruppe   —    ·    Vorschau" : "Gruppe   —");
        }
        badge(g, x, bottom, w / 2 - 3, "Aktionen   —");
        badge(g, x + w / 2 + 3, bottom, w / 2 - 3, "Chat   —");
        if (world.height() >= 170) {
            String hint = w >= 352 ? "Layoutvorschau   ·   Noch keine Spielverbindung" : "Layoutvorschau";
            int span = w >= 352 ? 352 : 140;
            badge(g, x + (w - span) / 2, bottom - 40, span, hint);
        }
        g.setClip(clip);
    }

    /** Paint a status strip.
     * @param g drawing context
     * @param x left edge
     * @param y top edge
     * @param width available width
     * @param text empty state
     */
    static void badge(Graphics2D g, int x, int y, int width, String text) {
        g.setColor(new Color(8, 38, 44, 204));
        g.fillRoundRect(x, y, width, 34, 12, 12);
        var clip = g.getClip();
        g.clipRect(x, y, width, 34);
        label(g, text, x + 12, y + 22, 13, CREAM);
        g.setClip(clip);
    }

    /** Active tool, with opaque controls even over a translucent body.
     * @param g drawing context
     * @param group current stack
     */
    private void group(Graphics2D g, Group group) {
        var b = group.box();
        int x = b.x();
        int y = b.y();
        var opacity = AlphaComposite.SrcOver.derive(group.opacity() / 100f);
        boolean map = desk.camera() != null && group.active() == Tools.Tool.MAP && !group.collapsed();
        if (!map) {
            g.setComposite(opacity);
            g.setColor(DARK);
            g.fillRect(x, y, b.width(), b.height());
            g.setComposite(AlphaComposite.SrcOver);
        }
        g.setColor(new Color(0x164248));
        g.fillRect(x, y, b.width(), TITLE);
        g.setColor(new Color(0x51746e));
        g.drawRect(x, y, b.width() - 1, b.height() - 1);
        if (!group.collapsed()) {
            if (group.active() == Tools.Tool.GRAPHICS) {
                diagnostics(g, group.body());
                return;
            }
            if (desk.visit != null || desk.meadow != null) {
                var clip = g.getClip();
                var body = group.body();
                g.clipRect(body.x(), body.y(), body.width(), body.height());
                if (map) g.setComposite(opacity);
                boolean drawn = desk.meadow != null ? desk.meadow.content(g, group.active(), body)
                        : desk.visit.content(g, group.active(), body);
                g.setComposite(AlphaComposite.SrcOver);
                g.setClip(clip);
                if (drawn) return;
            }
            String status = group.active() == Tools.Tool.EVENTS ? "Keine Systemmeldungen" : "Keine Spieldaten";
            label(g, status, x + 12, y + 58, 13, CREAM);
            String tabs = group.tabs().size() == 1 ? "" :
                    "Reiter " + (group.tabs().indexOf(group.active()) + 1) + " / " + group.tabs().size() + "    ·    ";
            label(g, tabs + group.opacity() + " %", x + 12, y + 82, 12, LIGHT);
        }
    }

    /** Paint diagnostic timing without replacing any gameplay cue.
     * @param g drawing context
     * @param body available tool region
     */
    private void diagnostics(Graphics2D g, Box body) {
        var clip = g.getClip();
        g.clipRect(body.x(), body.y(), body.width(), body.height());
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        int y = body.y() + 16;
        for (String line : desk.diagnostics()) {
            for (String part : MeadowFeedback.lines(g, line, Math.max(12, body.width() - 20))) {
                label(g, part, body.x() + 8, y, 12, CREAM);
                y += 14;
            }
        }
        g.setClip(clip);
    }

    /** Draw a label.
     * @param g drawing context
     * @param text caption
     * @param x left edge
     * @param y baseline
     * @param size design font size
     * @param ink foreground
     */
    static void label(Graphics2D g, String text, int x, int y, int size, Color ink) {
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, size));
        g.setColor(ink);
        g.drawString(text, x, y);
    }
}
