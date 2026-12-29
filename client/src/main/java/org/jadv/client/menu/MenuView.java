package org.jadv.client.menu;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;

/** A single transparent menu texture. The same transform places controls and maps pointer positions. */
@lombok.RequiredArgsConstructor
public final class MenuView {
    /** Size of the painted strip in design units. */
    private static final int WIDTH = 730;
    /** Design height at normal scale. */
    private static final int HEIGHT = 660;
    /** First row baseline is offset from this upper edge. */
    private static final int TOP = 305;
    /** Left edge shared by painting and hit testing. */
    private static final int LEFT = 66;
    /** Clickable width in design units. */
    private static final int BUTTON_WIDTH = 359;
    /** Clickable height in design units. */
    private static final int BUTTON_HEIGHT = 60;
    /** Step between choices. */
    private static final int STEP = 75;
    /** Gold detail. */
    private static final Color GOLD = new Color(0xffcd79);
    /** Text on dark backgrounds. */
    private static final Color CREAM = new Color(0xfff6df);
    /** Ink colour for a highlighted row. */
    private static final Color DARK = new Color(0x102e32);
    /** Shared game overlay. */
    private final Overlay overlay;
    /** Logical view scale relative to the window. */
    private float scale = 1;
    /** Vertical offset for narrow windows. */
    private float top;

    /** Keep the menu readable within the available logical extent.
     * @param width window width
     * @param height window height
     * @param sceneWidth viewport width
     * @param sceneHeight viewport height
     */
    public void resize(int width, int height, int sceneWidth, int sceneHeight) {
        scale = Math.min(height / (float) HEIGHT, width / 500f);
        top = (height - scale * HEIGHT) / 2;
        overlay.getPanel().setLocalScale(WIDTH * scale * sceneWidth / width, HEIGHT * scale * sceneHeight / height, 1);
        overlay.getPanel().setLocalTranslation(0, top * sceneHeight / height, 0);
    }

    /** Identify a row using window units, excluding the gap between buttons.
     * @param x horizontal pointer offset
     * @param y vertical pointer offset from the top
     * @param rows number of visible buttons
     * @return row or minus one for a miss
     */
    public int hit(float x, float y, int rows) {
        float offset = (y - top) / scale - TOP;
        int row = (int) (offset / STEP);
        return x / scale >= LEFT && x / scale < LEFT + BUTTON_WIDTH && offset >= 0 && row < rows
                && offset % STEP < BUTTON_HEIGHT ? row : -1;
    }

    /** Paint the current page and upload its RGBA rows in bottom-up order.
     * @param menu navigation state
     */
    public void draw(StartMenu menu) {
        overlay.draw(WIDTH, HEIGHT, g -> {
            g.setPaint(new GradientPaint(110, 0, new Color(6, 32, 38, 250),
                    WIDTH, 0, new Color(6, 32, 38, 0)));
            g.fillRect(0, 0, WIDTH, HEIGHT);
            g.setColor(GOLD);
            g.fillPolygon(new int[]{70, 80, 90, 80}, new int[]{87, 74, 87, 100}, 4);
            g.drawLine(99, 87, 166, 87);
            text(g, "D R A C H E N W I E S E", 179, 92, 13, GOLD);
            g.setFont(new Font(Font.SERIF, Font.BOLD, 60));
            g.setColor(CREAM);
            g.drawString("JAdventure", 64, 170);
            text(g, menu.getPage().title, 69, 232, 24, CREAM);
            String hint = switch (menu.getPage()) {
                case PROFILES -> "Mit wem möchtest du die Wiese erkunden?";
                default -> "Wähle deine Spielart.";
            };
            text(g, hint, 70, 264, 16, new Color(0xe4ebe2));
            for (int i = 0; i < menu.getPage().getChoices().size(); i++) {
                row(g, TOP + STEP * i, menu.getPage().getChoices().get(i), menu.getSelection() == i);
            }
            text(g, "↑ ↓   Auswahl       Enter   Öffnen       Esc   Zurück", 69, 627, 14, CREAM);
        });
    }

    /** Draw one keyboard or pointer target.
     * @param g drawing context
     * @param y row top
     * @param label command
     * @param active current choice
     */
    private static void row(Graphics2D g, int y, String label, boolean active) {
        g.setColor(active ? GOLD : new Color(8, 39, 43, 210));
        g.fillRoundRect(LEFT, y, BUTTON_WIDTH, BUTTON_HEIGHT, 16, 16);
        g.setColor(active ? CREAM : new Color(147, 177, 158, 150));
        g.setStroke(new BasicStroke(1.3f));
        g.drawRoundRect(LEFT, y, BUTTON_WIDTH, BUTTON_HEIGHT, 16, 16);
        Color ink = active ? DARK : CREAM;
        text(g, label, 89, y + 37, 19, ink);
        if (active) {
            g.setStroke(new BasicStroke(2.5f));
            g.drawPolyline(new int[]{389, 397, 389}, new int[]{y+23, y+30, y+37}, 3);
        }
    }

    /** Paint a label in the JDK's logical sans serif family.
     * @param g drawing context
     * @param label localized text
     * @param x left edge
     * @param y baseline
     * @param size design font size
     * @param ink foreground
     */
    private static void text(Graphics2D g, String label, int x, int y, int size, Color ink) {
        g.setFont(new Font(Font.SANS_SERIF, size >= 19 ? Font.BOLD : Font.PLAIN, size));
        g.setColor(ink);
        g.drawString(label, x, y);
    }
}
