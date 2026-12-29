package org.jadv.client.workspace.tools;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;

/** Shared text, colours and status strips for independent desktop tools. */
public final class ToolPaint {
    /** Static painting operations only. */
    private ToolPaint() {}

    /** Deep green chrome. */
    public static final Color DARK = new Color(0x08262c);
    /** Active accent. */
    public static final Color GOLD = new Color(0xffcd79);
    /** Quiet indicator text. */
    public static final Color LIGHT = new Color(0xb9d3ca);
    /** Visible labels. */
    public static final Color CREAM = new Color(0xfff6df);

    /** Paint a status strip.
     * @param g drawing context
     * @param x left edge
     * @param y top edge
     * @param width available width
     * @param text empty state
     */
    public static void badge(Graphics2D g, int x, int y, int width, String text) {
        g.setColor(new Color(8, 38, 44, 204));
        g.fillRoundRect(x, y, width, 34, 12, 12);
        var clip = g.getClip();
        g.clipRect(x, y, width, 34);
        label(g, text, x + 12, y + 22, 13, CREAM);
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
    public static void label(Graphics2D g, String text, int x, int y, int size, Color ink) {
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, size));
        g.setColor(ink);
        g.drawString(text, x, y);
    }
}
